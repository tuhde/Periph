package it.uhde.periph.chips.gas

import it.uhde.periph.connection.Connection
import java.io.IOException
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sqrt

/** SGP40 error: CRC mismatch, short read or a missing general-call connection. */
class Sgp40Exception(message: String) : IOException(message)

/**
 * One SGP40 VOC measurement.
 *
 * @property vocRaw `SRAW_VOC` ticks (0–65535)
 * @property vocIndex VOC Index: 0 during the initial blackout, otherwise 1–500
 */
data class Sgp40Measurement(val vocRaw: Int, val vocIndex: Int)

/**
 * Sensirion Gas Index Algorithm (VOC variant, default tuning): index 100 is the typical indoor
 * level, the learning time is 12 h and the first 46 samples (initial blackout) return 0.
 *
 * Port of Sensirion's open-source reference implementation
 * (https://github.com/Sensirion/gas-index-algorithm, version 3.2.0):
 * Copyright (c) 2022, Sensirion AG. All rights reserved. BSD 3-Clause License — redistribution and
 * use in source and binary forms, with or without modification, are permitted provided that the
 * copyright notice, the list of conditions and the disclaimer of the BSD 3-Clause License are
 * retained; the name of Sensirion AG may not be used to endorse derived products without
 * permission. Feed one raw sample per second to [process].
 */
class Sgp40GasIndexAlgorithm {
    private companion object {
        const val INITIAL_BLACKOUT = 45.0
        const val INDEX_GAIN = 230.0
        const val SRAW_STD_INITIAL = 50.0
        const val SRAW_STD_BONUS = 220.0
        const val TAU_INITIAL_MEAN = 20.0
        const val INIT_DURATION_MEAN = 3600.0 * 0.75
        const val INIT_TRANSITION_MEAN = 0.01
        const val TAU_INITIAL_VARIANCE = 2500.0
        const val INIT_DURATION_VARIANCE = 3600.0 * 1.45
        const val INIT_TRANSITION_VARIANCE = 0.01
        const val GATING_THRESHOLD = 340.0
        const val GATING_THRESHOLD_INITIAL = 510.0
        const val GATING_THRESHOLD_TRANSITION = 0.09
        const val GATING_MAX_DURATION_MINUTES = 60.0 * 3.0
        const val GATING_MAX_RATIO = 0.3
        const val SIGMOID_L = 500.0
        const val SIGMOID_K = -0.0065
        const val SIGMOID_X0 = 213.0
        const val INDEX_OFFSET = 100.0
        const val LP_TAU_FAST = 20.0
        const val LP_TAU_SLOW = 500.0
        const val LP_ALPHA = -0.2
        const val SRAW_MINIMUM = 20000
        const val TAU_MEAN_HOURS = 12.0
        const val TAU_VARIANCE_HOURS = 12.0
        const val GAMMA_SCALING = 64.0
        const val ADDITIONAL_GAMMA_MEAN_SCALING = 8.0
        const val FIX16_MAX = 32767.0
        const val INTERVAL = 1.0

        fun sigmoid(k: Double, x0: Double, sample: Double): Double {
            val x = k * (sample - x0)
            return when {
                x < -50.0 -> 1.0
                x > 50.0 -> 0.0
                else -> 1.0 / (1.0 + exp(x))
            }
        }

        fun sigmoidScaled(sample: Double): Double {
            val x = SIGMOID_K * (sample - SIGMOID_X0)
            return when {
                x < -50.0 -> SIGMOID_L
                x > 50.0 -> 0.0
                sample >= 0.0 -> {
                    // the VOC offset default (100) is not 1, so shift = (L - 5 * offset) / 4 = 0
                    val shift = (SIGMOID_L - 5.0 * INDEX_OFFSET) / 4.0
                    (SIGMOID_L + shift) / (1.0 + exp(x)) - shift
                }
                else -> SIGMOID_L / (1.0 + exp(x))
            }
        }
    }

    private var uptime = 0.0
    private var sraw = 0.0
    private var gasIndex = 0.0
    private var initialized = false
    private var mean = 0.0
    private var srawOffset = 0.0
    private var std = SRAW_STD_INITIAL
    private var gammaMean = 0.0
    private var gammaVariance = 0.0
    private var gammaInitialMean = 0.0
    private var gammaInitialVariance = 0.0
    private var gMean = 0.0
    private var gVariance = 0.0
    private var uptimeGamma = 0.0
    private var uptimeGating = 0.0
    private var gatingDurationMinutes = 0.0
    private var moxStd = 0.0
    private var moxMean = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var x1 = 0.0
    private var x2 = 0.0
    private var x3 = 0.0
    private var lpInitialized = false

    init {
        reset()
    }

    /** Re-initialises all state (drops the learned baseline; the blackout restarts). */
    fun reset() {
        uptime = 0.0
        sraw = 0.0
        gasIndex = 0.0
        initialized = false
        mean = 0.0
        srawOffset = 0.0
        std = SRAW_STD_INITIAL
        val h = INTERVAL / 3600.0
        gammaMean = (ADDITIONAL_GAMMA_MEAN_SCALING * GAMMA_SCALING * h) / (TAU_MEAN_HOURS + h)
        gammaVariance = (GAMMA_SCALING * h) / (TAU_VARIANCE_HOURS + h)
        gammaInitialMean = (ADDITIONAL_GAMMA_MEAN_SCALING * GAMMA_SCALING * INTERVAL) / (TAU_INITIAL_MEAN + INTERVAL)
        gammaInitialVariance = (GAMMA_SCALING * INTERVAL) / (TAU_INITIAL_VARIANCE + INTERVAL)
        gMean = 0.0
        gVariance = 0.0
        uptimeGamma = 0.0
        uptimeGating = 0.0
        gatingDurationMinutes = 0.0
        moxStd = std
        moxMean = mean + srawOffset
        a1 = INTERVAL / (LP_TAU_FAST + INTERVAL)
        a2 = INTERVAL / (LP_TAU_SLOW + INTERVAL)
        lpInitialized = false
        x1 = 0.0
        x2 = 0.0
        x3 = 0.0
    }

    private fun calculateGamma() {
        val limit = FIX16_MAX - INTERVAL
        if (uptimeGamma < limit) uptimeGamma += INTERVAL
        if (uptimeGating < limit) uptimeGating += INTERVAL
        val sigmoidGammaMean = sigmoid(INIT_TRANSITION_MEAN, INIT_DURATION_MEAN, uptimeGamma)
        val gammaMeanNow = gammaMean + (gammaInitialMean - gammaMean) * sigmoidGammaMean
        val gatingThresholdMean = GATING_THRESHOLD + (GATING_THRESHOLD_INITIAL - GATING_THRESHOLD) *
            sigmoid(INIT_TRANSITION_MEAN, INIT_DURATION_MEAN, uptimeGating)
        val sigmoidGatingMean = sigmoid(GATING_THRESHOLD_TRANSITION, gatingThresholdMean, gasIndex)
        gMean = sigmoidGatingMean * gammaMeanNow
        val sigmoidGammaVariance = sigmoid(INIT_TRANSITION_VARIANCE, INIT_DURATION_VARIANCE, uptimeGamma)
        val gammaVarianceNow = gammaVariance +
            (gammaInitialVariance - gammaVariance) * (sigmoidGammaVariance - sigmoidGammaMean)
        val gatingThresholdVariance = GATING_THRESHOLD + (GATING_THRESHOLD_INITIAL - GATING_THRESHOLD) *
            sigmoid(INIT_TRANSITION_VARIANCE, INIT_DURATION_VARIANCE, uptimeGating)
        val sigmoidGatingVariance = sigmoid(GATING_THRESHOLD_TRANSITION, gatingThresholdVariance, gasIndex)
        gVariance = sigmoidGatingVariance * gammaVarianceNow
        gatingDurationMinutes += (INTERVAL / 60.0) *
            ((1.0 - sigmoidGatingMean) * (1.0 + GATING_MAX_RATIO) - GATING_MAX_RATIO)
        if (gatingDurationMinutes < 0.0) gatingDurationMinutes = 0.0
        if (gatingDurationMinutes > GATING_MAX_DURATION_MINUTES) uptimeGating = 0.0
    }

    private fun estimatorProcess(rawSample: Double) {
        if (!initialized) {
            initialized = true
            srawOffset = rawSample
            mean = 0.0
            return
        }
        if (mean >= 100.0 || mean <= -100.0) {
            srawOffset += mean
            mean = 0.0
        }
        val s = rawSample - srawOffset
        calculateGamma()
        val delta = (s - mean) / GAMMA_SCALING
        val c = if (delta < 0.0) std - delta else std + delta
        var scaling = 1.0
        if (c > 1440.0) scaling = (c / 1440.0) * (c / 1440.0)
        std = sqrt(scaling * (GAMMA_SCALING - gVariance)) *
            sqrt(std * (std / (GAMMA_SCALING * scaling)) + (gVariance * delta / scaling) * delta)
        mean += (gMean * delta) / ADDITIONAL_GAMMA_MEAN_SCALING
    }

    private fun lowpass(sample: Double): Double {
        if (!lpInitialized) {
            x1 = sample
            x2 = sample
            x3 = sample
            lpInitialized = true
        }
        x1 = (1.0 - a1) * x1 + a1 * sample
        x2 = (1.0 - a2) * x2 + a2 * sample
        val delta = abs(x1 - x2)
        val tau = (LP_TAU_SLOW - LP_TAU_FAST) * exp(LP_ALPHA * delta) + LP_TAU_FAST
        val a3 = INTERVAL / (INTERVAL + tau)
        x3 = (1.0 - a3) * x3 + a3 * sample
        return x3
    }

    /**
     * Feeds one raw sample (one per second) and returns the VOC Index.
     *
     * @param rawTicks `SRAW_VOC` ticks (0–65535)
     * @return 0 during the initial blackout (first 46 samples), otherwise 1–500
     */
    fun process(rawTicks: Int): Int {
        if (uptime <= INITIAL_BLACKOUT) {
            uptime += INTERVAL
        } else {
            var s = rawTicks
            if (s > 0 && s < 65000) {
                if (s < SRAW_MINIMUM + 1) s = SRAW_MINIMUM + 1
                else if (s > SRAW_MINIMUM + 32767) s = SRAW_MINIMUM + 32767
                sraw = (s - SRAW_MINIMUM).toDouble()
            }
            val model = ((sraw - moxMean) / (-1.0 * (moxStd + SRAW_STD_BONUS))) * INDEX_GAIN
            gasIndex = sigmoidScaled(model)
            gasIndex = lowpass(gasIndex)
            if (gasIndex < 0.5) gasIndex = 0.5
            if (sraw > 0.0) {
                estimatorProcess(sraw)
                moxStd = std
                moxMean = mean + srawOffset
            }
        }
        return (gasIndex + 0.5).toInt()
    }
}

/**
 * SGP40 MOx VOC sensor (Sensirion) — minimal driver: [init] reads the serial number (presence
 * check), [read] returns the raw signal and the VOC Index.
 *
 * The SGP40 speaks a command protocol on I²C (fixed address 0x59): a 16-bit command is written MSB
 * first, optionally followed by parameter words each with a CRC-8 (polynomial 0x31, init 0xFF);
 * commands themselves carry no CRC. The response is read in a separate transaction after the
 * measurement duration as 16-bit words, each followed by a CRC-8. There is no register file, so the
 * driver uses a plain [Connection].
 *
 * No measurement is started by [init]; the hotplate starts with the first [read]. Call [read] once
 * per second (the caller owns the cadence). Defaults: compensation 50 %RH / 25 °C,
 * [Sgp40GasIndexAlgorithm] with default tuning. The constructor does no bus access.
 *
 * @param connection plain I²C connection bound to address 0x59
 */
open class Sgp40Minimal(protected val connection: Connection) {

    companion object {
        /** Fixed 7-bit I²C address. */
        const val ADDRESS = 0x59

        internal const val CMD_MEASURE_RAW = 0x260F
        internal const val CMD_SELF_TEST = 0x280E
        internal const val CMD_HEATER_OFF = 0x3615
        internal const val CMD_GET_SERIAL_NUMBER = 0x3682
        internal const val GENERAL_CALL_RESET = 0x06
        internal const val SELF_TEST_PASSED = 0xD4

        internal const val DEFAULT_RH_TICKS = 0x8000
        internal const val DEFAULT_T_TICKS = 0x6666

        internal const val MEASURE_MS = 30L
        internal const val SELF_TEST_MS = 320L
        internal const val SHORT_MS = 1L
        internal const val RESET_MS = 1L

        /**
         * Sensirion CRC-8 (polynomial 0x31, init 0xFF; `crc8([0xBE, 0xEF]) == 0x92`).
         *
         * @param data bytes
         * @param offset first byte
         * @param length number of bytes
         * @return the CRC
         */
        @JvmStatic
        @JvmOverloads
        fun crc8(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
            var crc = 0xFF
            for (i in offset until offset + length) {
                crc = crc xor (data[i].toInt() and 0xFF)
                repeat(8) { crc = if (crc and 0x80 != 0) ((crc shl 1) xor 0x31) and 0xFF else (crc shl 1) and 0xFF }
            }
            return crc
        }

        /**
         * Converts relative humidity and temperature to the two 16-bit compensation ticks.
         *
         * @param humidityRh relative humidity, %RH (clamped to 0–100)
         * @param temperatureC temperature, °C (clamped to -45–130)
         * @return `[rhTicks, tTicks]` — `round(RH × 65535 / 100)` and `round((T + 45) × 65535 / 175)`
         */
        @JvmStatic
        fun compensationTicks(humidityRh: Double, temperatureC: Double): IntArray {
            val rh = humidityRh.coerceIn(0.0, 100.0)
            val t = temperatureC.coerceIn(-45.0, 130.0)
            return intArrayOf(floor(rh * 65535.0 / 100.0 + 0.5).toInt(), floor((t + 45.0) * 65535.0 / 175.0 + 0.5).toInt())
        }
    }

    internal val algorithm = Sgp40GasIndexAlgorithm()
    internal var rhTicks = DEFAULT_RH_TICKS
    internal var tTicks = DEFAULT_T_TICKS

    /** Waits the given milliseconds (replaceable in tests). */
    internal var sleeper: (Long) -> Unit = { ms ->
        if (ms > 0) {
            try {
                Thread.sleep(ms)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("interrupted", e)
            }
        }
    }

    internal fun sleep(ms: Long) = sleeper(ms)

    internal fun command(cmd: Int, vararg words: Int) {
        val b = ByteArray(2 + 3 * words.size)
        b[0] = (cmd shr 8).toByte()
        b[1] = cmd.toByte()
        words.forEachIndexed { i, w ->
            b[2 + 3 * i] = (w shr 8).toByte()
            b[3 + 3 * i] = w.toByte()
            b[4 + 3 * i] = crc8(b, 2 + 3 * i, 2).toByte()
        }
        connection.write(b)
    }

    internal fun readWords(cmd: Int, count: Int, delayMs: Long, vararg params: Int): IntArray {
        command(cmd, *params)
        sleep(delayMs)
        val b = connection.read(3 * count)
        if (b == null || b.size != 3 * count) throw Sgp40Exception("SGP40 short read")
        return IntArray(count) { i ->
            if (crc8(b, 3 * i, 2) != (b[3 * i + 2].toInt() and 0xFF)) throw Sgp40Exception("SGP40 CRC mismatch")
            ((b[3 * i].toInt() and 0xFF) shl 8) or (b[3 * i + 1].toInt() and 0xFF)
        }
    }

    internal fun measureRaw(rh: Int, t: Int): Int = readWords(CMD_MEASURE_RAW, 1, MEASURE_MS, rh, t)[0]

    /**
     * Reads the serial number (presence check); no measurement is started.
     *
     * @throws IOException on a bus error or a CRC mismatch
     */
    @Synchronized
    open fun init() {
        readWords(CMD_GET_SERIAL_NUMBER, 3, SHORT_MS)
    }

    /**
     * Measures the VOC signal (`0x260F` with the stored compensation, 30 ms) and returns the raw
     * ticks and the VOC Index. Call once per second; the first 46 samples (initial blackout) report
     * a VOC Index of 0. On an error the algorithm is not advanced.
     *
     * @return raw ticks and VOC Index
     * @throws Sgp40Exception on a CRC mismatch or a short read
     */
    @Synchronized
    open fun read(): Sgp40Measurement {
        val raw = measureRaw(rhTicks, tTicks)
        return Sgp40Measurement(raw, algorithm.process(raw))
    }
}
