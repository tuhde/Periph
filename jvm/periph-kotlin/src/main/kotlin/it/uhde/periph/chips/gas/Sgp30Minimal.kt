package it.uhde.periph.chips.gas

import it.uhde.periph.connection.Connection
import java.io.IOException
import kotlin.math.exp

/** SGP30 error: CRC mismatch, short read or a missing general-call connection. */
class Sgp30Exception(message: String) : IOException(message)

/**
 * One SGP30 air-quality measurement.
 *
 * @property co2eqPpm CO₂ equivalent, ppm (400–60000)
 * @property tvocPpb total VOC, ppb (0–60000)
 */
data class Sgp30Measurement(val co2eqPpm: Int, val tvocPpb: Int)

/**
 * SGP30 MOx gas sensor (Sensirion) — minimal driver: [init] starts the air-quality algorithm,
 * [read] returns CO₂eq and TVOC.
 *
 * The SGP30 speaks a command protocol on I²C (fixed address 0x58): a 16-bit command is written MSB
 * first, optionally followed by parameter words each with a CRC-8 (polynomial 0x31, init 0xFF);
 * the response is read in a separate transaction after the measurement duration as 16-bit words,
 * each followed by a CRC-8. There is no register file, so the driver uses a plain [Connection].
 *
 * The SGP30 is a 1.8 V device (VDD and VDDH 1.62–1.98 V). Call [read] once per second (the caller
 * owns the cadence); the first 15 s return 400 ppm / 0 ppb. Chip defaults (not rewritten):
 * humidity compensation with the on-chip default 11.57 g/m³, no baseline restore. The constructor
 * does no bus access.
 *
 * @param connection plain I²C connection bound to address 0x58
 */
open class Sgp30Minimal(protected val connection: Connection) {

    companion object {
        /** Fixed 7-bit I²C address. */
        const val ADDRESS = 0x58

        internal const val CMD_INIT_AIR_QUALITY = 0x2003
        internal const val CMD_MEASURE_AIR_QUALITY = 0x2008
        internal const val CMD_GET_BASELINE = 0x2015
        internal const val CMD_SET_BASELINE = 0x201E
        internal const val CMD_SET_HUMIDITY = 0x2061
        internal const val CMD_MEASURE_TEST = 0x2032
        internal const val CMD_GET_FEATURE_SET = 0x202F
        internal const val CMD_MEASURE_RAW = 0x2050
        internal const val CMD_GET_SERIAL_ID = 0x3682
        internal const val GENERAL_CALL_RESET = 0x06
        internal const val SELF_TEST_PASSED = 0xD400

        internal const val INIT_MS = 10L
        internal const val MEASURE_MS = 12L
        internal const val RAW_MS = 25L
        internal const val BASELINE_MS = 10L
        internal const val HUMIDITY_MS = 10L
        internal const val TEST_MS = 220L
        internal const val FEATURE_MS = 10L
        internal const val SERIAL_MS = 1L
        internal const val RESET_MS = 1L
        internal const val CMD_MS = 10L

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
         * Absolute humidity from relative humidity and temperature:
         * `216.7 × (RH/100 × 6.112 × exp(17.62 T / (243.12 + T))) / (273.15 + T)`.
         *
         * @param humidityRh relative humidity, %RH
         * @param temperatureC temperature, °C
         * @return absolute humidity, g/m³
         */
        @JvmStatic
        fun absoluteHumidity(humidityRh: Double, temperatureC: Double): Double {
            val t = temperatureC
            return 216.7 * (humidityRh / 100.0 * 6.112 * exp(17.62 * t / (243.12 + t))) / (273.15 + t)
        }
    }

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

    internal fun readWords(cmd: Int, count: Int, delayMs: Long): IntArray {
        command(cmd)
        sleep(delayMs)
        val b = connection.read(3 * count)
        if (b == null || b.size != 3 * count) throw Sgp30Exception("SGP30 short read")
        return IntArray(count) { i ->
            if (crc8(b, 3 * i, 2) != (b[3 * i + 2].toInt() and 0xFF)) throw Sgp30Exception("SGP30 CRC mismatch")
            ((b[3 * i].toInt() and 0xFF) shl 8) or (b[3 * i + 1].toInt() and 0xFF)
        }
    }

    internal fun initAirQualityCommand() {
        command(CMD_INIT_AIR_QUALITY)
        sleep(INIT_MS)
    }

    /**
     * Reads the serial ID (presence check) and sends `Init_air_quality` (10 ms).
     *
     * @throws IOException on a bus error or a CRC mismatch
     */
    @Synchronized
    open fun init() {
        readWords(CMD_GET_SERIAL_ID, 3, SERIAL_MS)
        initAirQualityCommand()
    }

    /**
     * Measures the air quality (`Measure_air_quality`, 0x2008, 12 ms) and reads CO₂eq and TVOC
     * with both CRCs checked. Call once per second.
     *
     * @return CO₂eq (ppm) and TVOC (ppb)
     * @throws Sgp30Exception on a CRC mismatch or a short read
     */
    @Synchronized
    open fun read(): Sgp30Measurement {
        val w = readWords(CMD_MEASURE_AIR_QUALITY, 2, MEASURE_MS)
        return Sgp30Measurement(w[0], w[1])
    }
}
