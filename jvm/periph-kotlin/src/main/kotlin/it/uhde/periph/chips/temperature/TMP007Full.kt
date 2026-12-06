package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * TMP007 full interface — extends [TMP007Minimal] with the conversion rate, transient correction,
 * power-down and reset, raw counts, thermopile voltage, status flags, the four temperature limits,
 * the alert mode, the (volatile) calibration coefficients and the ALERT interrupt API.
 *
 * Every configuration change is a read-modify-write on the chip's `CONFIG` or `STATUS_MASK`
 * register. The nonvolatile memory store command is deliberately not supported.
 *
 * [onInterrupt] uses `connection.intPin()` on the falling edge (`ALERT` is active low) if wired,
 * otherwise a polling thread (one conversion time per poll) that reports an enabled flag.
 *
 * @param connection configured I²C connection bound to the device (0x40–0x47)
 */
class TMP007Full(connection: RegisterConnection) : TMP007Minimal(connection) {

    companion object {
        /** Interrupt source: conversion ready (`CRTF`). */
        const val SOURCE_CONVERSION_READY = 0x4000

        /** Interrupt source: object temperature above the high limit (`OHF`). */
        const val SOURCE_OBJECT_HIGH = 0x2000

        /** Interrupt source: object temperature below the low limit (`OLF`, interrupt mode only). */
        const val SOURCE_OBJECT_LOW = 0x1000

        /** Interrupt source: die temperature above the high limit (`LHF`). */
        const val SOURCE_DIE_HIGH = 0x0800

        /** Interrupt source: die temperature below the low limit (`LLF`, interrupt mode only). */
        const val SOURCE_DIE_LOW = 0x0400

        /** Interrupt source: data invalid (`nDVF`). */
        const val SOURCE_DATA_INVALID = 0x0200

        /** Interrupt source: memory corrupt (`MCRPT`). */
        const val SOURCE_MEMORY_CORRUPT = 0x0100

        private const val VOLTAGE_LSB_V = 156.25e-9
        private const val LIMIT_LSB_C = 0.5
        private const val CONFIG_RST = 0x8000
        private const val CONFIG_MOD = 0x1000
        private const val CONFIG_CR_MASK = 0x0E00
        private const val CONFIG_CR_SHIFT = 9
        private const val CONFIG_TC = 0x0040
        private const val CONFIG_COMP = 0x0020
        private const val STATUS_ALRTEN = 0x8000
        private const val SOURCE_MASK = 0x7F00
        private val CONVERSION_TIMES = doubleArrayOf(0.26, 0.51, 1.01, 2.01, 4.01, 1.0, 4.0, 4.0)

        private val COEFF_NAMES = arrayOf("S0", "A1", "A2", "B0", "B1", "B2", "C2", "TC0", "TC1")
        private val COEFF_REGS = intArrayOf(0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x12)
        private val COEFF_LSB = doubleArrayOf(4.5475e-18, 3.815e-06, 5.96e-08, 1.5625e-07, 6.1035e-10,
            9.5367e-12, 4.768e-02, 5e-06, 3.125e-02)
        private val COEFF_SIGNED = booleanArrayOf(false, true, true, true, true, true, true, true, true)
        private val COEFF_SHIFT = intArrayOf(0, 0, 0, 0, 0, 0, 4, 0, 0)
        private val COEFF_BITS = intArrayOf(16, 16, 16, 16, 16, 16, 12, 16, 16)

        private fun encodeLimit(celsius: Double): Int {
            val c = celsius.coerceIn(-256.0, 255.5)
            val counts = if (c >= 0) Math.floor(c / LIMIT_LSB_C + 0.5).toLong() else -Math.floor(-c / LIMIT_LSB_C + 0.5).toLong()
            return ((counts and 0x3FF) shl 6).toInt()
        }

        private fun checkSource(source: Int) {
            require(source > 0 && (source and SOURCE_MASK.inv()) == 0) { "source must be a combination of SOURCE_* constants" }
        }

        private fun coefficientIndex(name: String): Int = COEFF_NAMES.indexOf(name)
    }

    private val edgeHandler = EdgeHandler { handleEdge() }

    @Volatile
    private var callback: ((Int) -> Unit)? = null
    private var intPin: InputPin? = null

    @Volatile
    private var polling = false
    private var pollThread: Thread? = null

    private fun updateConfig(clear: Int, set: Int) {
        // Any CONFIG write restarts the conversion.
        writeWord(REG_CONFIG, (readWord(REG_CONFIG) and (clear or CONFIG_RST).inv() and 0xFFFF) or set)
        resultReady = false
    }

    /**
     * Set the conversion rate / averaging (`CR`) and restart the conversion.
     *
     * @param rate 0..7: 0 = 1 avg 0.26 s, 1 = 2 avg 0.51 s, 2 = 4 avg 1.01 s (default), 3 = 8 avg
     *   2.01 s, 4 = 16 avg 4.01 s, 5 = 1 avg per 1 s, 6 = 2 avg per 4 s, 7 = 4 avg per 4 s
     * @throws IOException on bus error
     * @throws IllegalArgumentException if rate is not 0–7
     */
    fun setConversionRate(rate: Int) {
        require(rate in 0..7) { "rate must be 0..7" }
        updateConfig(CONFIG_CR_MASK, rate shl CONFIG_CR_SHIFT)
    }

    /**
     * Seconds per result for the configured conversion rate (reads `CONFIG`).
     *
     * @return 0.26 / 0.51 / 1.01 / 2.01 / 4.01 / 1.0 / 4.0 / 4.0 s
     * @throws IOException on bus error
     */
    fun conversionTime(): Double = CONVERSION_TIMES[(readWord(REG_CONFIG) and CONFIG_CR_MASK) shr CONFIG_CR_SHIFT]

    /**
     * Enable or disable the transient correction and output filter (`TC`).
     *
     * @param enable true to enable (default), false to disable
     * @throws IOException on bus error
     */
    fun setTransientCorrection(enable: Boolean) = updateConfig(CONFIG_TC, if (enable) CONFIG_TC else 0)

    /**
     * Enter power-down (`MOD` = 0); the registers keep their values.
     *
     * @throws IOException on bus error
     */
    fun powerDown() = updateConfig(CONFIG_MOD, 0)

    /**
     * Resume conversions (`MOD` = 1); the first result follows after one conversion time.
     *
     * @throws IOException on bus error
     */
    fun powerUp() = updateConfig(0, CONFIG_MOD)

    /**
     * Software reset (`RST`): restores the power-on registers, waits 50 ms and re-checks the device ID.
     *
     * @throws IOException on bus error or a wrong device ID
     */
    fun reset() {
        writeWord(REG_CONFIG, CONFIG_RST)
        Thread.sleep(50)
        resultReady = false
        if (readWord(REG_DEVICE_ID) != DEVICE_ID) throw IOException("TMP007: unexpected device ID")
    }

    /**
     * Read the thermopile voltage.
     *
     * @return sensor voltage in V (156.25 nV/LSB, ±5.12 mV)
     * @throws IOException on bus error
     */
    fun sensorVoltage(): Double = Register.toSigned(readWord(REG_SENSOR_VOLTAGE), 16) * VOLTAGE_LSB_V

    /**
     * Read the raw object temperature count.
     *
     * @return signed 14-bit count (0.03125 °C/LSB)
     * @throws IOException on bus error
     */
    fun objectTemperatureRaw(): Int = Register.toSigned(readWord(REG_TOBJ), 16) shr 2

    /**
     * Read the raw die temperature count.
     *
     * @return signed 14-bit count (0.03125 °C/LSB)
     * @throws IOException on bus error
     */
    fun dieTemperatureRaw(): Int = Register.toSigned(readWord(REG_TDIE), 16) shr 2

    /**
     * Report a finished conversion (`CRTF`); reading `STATUS` clears it.
     *
     * @return true if a new result is available
     * @throws IOException on bus error
     */
    fun dataReady(): Boolean = (readWord(REG_STATUS) and STATUS_CRTF) != 0

    /**
     * Report whether the object temperature is valid (`TOBJ` bit 0, `nDV` = 0).
     *
     * @return true if valid
     * @throws IOException on bus error
     */
    fun dataValid(): Boolean = (readWord(REG_TOBJ) and 0x0001) == 0

    /**
     * Read the `STATUS` register (clears latched interrupt-mode flags).
     *
     * @return register value (`ALRTF`, `CRTF`, `OHF`, `OLF`, `LHF`, `LLF`, `nDVF`, `MCRPT`, `DOF` in bits 15..7)
     * @throws IOException on bus error
     */
    fun readStatus(): Int = readWord(REG_STATUS)

    private fun getLimit(reg: Int): Double = (Register.toSigned(readWord(reg), 16) shr 6) * LIMIT_LSB_C

    /**
     * Set the object temperature limits (`OLF` / `OHF` sources).
     *
     * @param low low limit in °C
     * @param high high limit in °C; both rounded to 0.5 °C and clamped to −256…+255.5 °C
     * @throws IOException on bus error
     */
    fun setObjectLimits(low: Double, high: Double) {
        writeWord(REG_TOBJ_LOW, encodeLimit(low))
        writeWord(REG_TOBJ_HIGH, encodeLimit(high))
    }

    /**
     * Read the object temperature limits.
     *
     * @return `{low, high}` in °C
     * @throws IOException on bus error
     */
    fun getObjectLimits(): DoubleArray = doubleArrayOf(getLimit(REG_TOBJ_LOW), getLimit(REG_TOBJ_HIGH))

    /**
     * Set the die temperature limits (`LLF` / `LHF` sources).
     *
     * @param low low limit in °C
     * @param high high limit in °C; both rounded to 0.5 °C and clamped to −256…+255.5 °C
     * @throws IOException on bus error
     */
    fun setDieLimits(low: Double, high: Double) {
        writeWord(REG_TDIE_LOW, encodeLimit(low))
        writeWord(REG_TDIE_HIGH, encodeLimit(high))
    }

    /**
     * Read the die temperature limits.
     *
     * @return `{low, high}` in °C
     * @throws IOException on bus error
     */
    fun getDieLimits(): DoubleArray = doubleArrayOf(getLimit(REG_TDIE_LOW), getLimit(REG_TDIE_HIGH))

    /**
     * Select the alert mode (`INT/COMP`). In interrupt mode the flags latch until `STATUS` is read;
     * in comparator mode they follow the condition and `OLF`/`LLF` read 0.
     *
     * @param comparator true for comparator mode, false for interrupt mode
     * @throws IOException on bus error
     */
    fun setAlertMode(comparator: Boolean) = updateConfig(CONFIG_COMP, if (comparator) CONFIG_COMP else 0)

    /**
     * Read the device ID register.
     *
     * @return 0x0078
     * @throws IOException on bus error
     */
    fun deviceId(): Int = readWord(REG_DEVICE_ID)

    /**
     * Read the calibration coefficients.
     *
     * @return map with the keys `S0, A1, A2, B0, B1, B2, C2, TC0, TC1`
     * @throws IOException on bus error
     */
    fun getCoefficients(): Map<String, Double> {
        val result = LinkedHashMap<String, Double>()
        for (i in COEFF_NAMES.indices) {
            val word = readWord(COEFF_REGS[i]) shr COEFF_SHIFT[i]
            val counts = if (COEFF_SIGNED[i]) Register.toSigned(word, COEFF_BITS[i]) else word
            result[COEFF_NAMES[i]] = counts * COEFF_LSB[i]
        }
        return result
    }

    /**
     * Write calibration coefficients to the volatile registers (lost at reset; the nonvolatile
     * store command is deliberately not supported).
     *
     * @param coefficients any of `S0, A1, A2, B0, B1, B2, C2, TC0, TC1`
     * @throws IOException on bus error
     * @throws IllegalArgumentException on an unknown coefficient name
     */
    fun setCoefficients(coefficients: Map<String, Double>) {
        for (name in coefficients.keys) require(coefficientIndex(name) >= 0) { "unknown coefficient $name" }
        for ((name, value) in coefficients) {
            val i = coefficientIndex(name)
            val bits = COEFF_BITS[i]
            val lo = if (COEFF_SIGNED[i]) -(1L shl (bits - 1)) else 0L
            val hi = if (COEFF_SIGNED[i]) (1L shl (bits - 1)) - 1 else (1L shl bits) - 1
            val counts = Math.round(value / COEFF_LSB[i]).coerceIn(lo, hi)
            writeWord(COEFF_REGS[i], (((counts and ((1L shl bits) - 1)) shl COEFF_SHIFT[i]) and 0xFFFF).toInt())
        }
    }

    /**
     * Enable interrupt sources in `STATUS_MASK` and the ALERT pin (`ALRTEN`).
     *
     * @param source one or more `SOURCE_*` constants (bit-or)
     * @throws IOException on bus error
     * @throws IllegalArgumentException if source contains other bits
     */
    fun enableInterrupt(source: Int) {
        checkSource(source)
        writeWord(REG_STATUS_MASK, readWord(REG_STATUS_MASK) or STATUS_ALRTEN or source)
    }

    /**
     * Disable interrupt sources in `STATUS_MASK`.
     *
     * @param source one or more `SOURCE_*` constants (bit-or)
     * @throws IOException on bus error
     * @throws IllegalArgumentException if source contains other bits
     */
    fun disableInterrupt(source: Int) {
        checkSource(source)
        writeWord(REG_STATUS_MASK, readWord(REG_STATUS_MASK) and source.inv() and 0xFFFF)
    }

    /**
     * Read `STATUS` (clears latched interrupt-mode flags).
     *
     * @return the `STATUS` word; test it against the `SOURCE_*` masks
     * @throws IOException on bus error
     */
    fun pollInterrupt(): Int = readWord(REG_STATUS)

    /**
     * Subscribe to ALERT events. Enable the wanted sources first with [enableInterrupt].
     *
     * @param callback called with the `STATUS` word
     * @param intPin ALERT pin armed on the falling edge; defaults to `connection.intPin()`, and
     *   null forces the polling fallback
     * @throws IOException on bus error
     */
    fun onInterrupt(callback: (Int) -> Unit, intPin: InputPin? = connection.intPin()) {
        offInterrupt()
        this.callback = callback
        if (intPin != null) {
            this.intPin = intPin
            intPin.onEdge(edgeHandler, EdgeTrigger.FALLING)
        } else {
            startPolling()
        }
    }

    /** Unsubscribe and stop delivery; the interrupt sources stay as configured. */
    fun offInterrupt() {
        callback = null
        intPin?.offEdge(edgeHandler)
        intPin = null
        polling = false
        pollThread?.interrupt()
        pollThread = null
    }

    private fun startPolling() {
        polling = true
        pollThread = Thread({
            while (polling) {
                var period = 1000L
                try {
                    val status = pollInterrupt()
                    val cb = callback
                    if ((status and readWord(REG_STATUS_MASK) and SOURCE_MASK) != 0 && cb != null) cb(status)
                    period = Math.max(10L, Math.round(conversionTime() * 1000))
                } catch (e: IOException) {
                    // bus error; retry on the next tick
                }
                try {
                    Thread.sleep(period)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@Thread
                }
            }
        }, "tmp007-poll").also {
            it.isDaemon = true
            it.start()
        }
    }

    private fun handleEdge() {
        try {
            val status = pollInterrupt()
            callback?.invoke(status)
        } catch (e: IOException) {
            // bus error; wait for the next edge rather than propagating
        }
    }
}
