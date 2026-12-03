package it.uhde.periph.chips.gas

import it.uhde.periph.connection.Connection
import java.io.IOException
import java.nio.ByteBuffer

/** SPS30 error: CRC mismatch, short read or data-ready timeout. */
class Sps30Exception(message: String) : IOException(message)

/**
 * Mass concentrations in µg/m³.
 *
 * @property pm1_0 PM1.0, µg/m³
 * @property pm2_5 PM2.5, µg/m³
 * @property pm4_0 PM4.0, µg/m³
 * @property pm10 PM10, µg/m³
 */
data class Sps30Mass(val pm1_0: Double, val pm2_5: Double, val pm4_0: Double, val pm10: Double)

/**
 * Cumulative number concentrations in 1/cm³ (particles from 0.3 µm up to the bin size).
 *
 * @property nc0_5 0.3–0.5 µm, 1/cm³
 * @property nc1_0 0.3–1.0 µm, 1/cm³
 * @property nc2_5 0.3–2.5 µm, 1/cm³
 * @property nc4_0 0.3–4.0 µm, 1/cm³
 * @property nc10 0.3–10 µm, 1/cm³
 */
data class Sps30NumberConcentration(val nc0_5: Double, val nc1_0: Double, val nc2_5: Double, val nc4_0: Double, val nc10: Double)

/**
 * All ten measured values.
 *
 * @property mass mass concentrations, µg/m³
 * @property number number concentrations, 1/cm³
 * @property typicalSizeUm typical particle size, µm
 */
data class Sps30Measurement(val mass: Sps30Mass, val number: Sps30NumberConcentration, val typicalSizeUm: Double)

/**
 * SPS30 — laser particulate matter sensor (Sensirion), minimal driver.
 *
 * The SPS30 speaks a pointer protocol on I²C (fixed address `0x69`, SEL tied to GND before
 * power-up): a 16-bit pointer address is written MSB first ("set pointer"), optionally followed by
 * data words each with a CRC-8 (polynomial 0x31, init 0xFF); a read returns 16-bit words, each
 * followed by a CRC-8. There is no register file, so the driver uses a plain [Connection].
 *
 * [init] reads the article code (presence check) and starts the measurement (the fan starts; first
 * valid values after < 8 s). [read] waits for the next sample (one per second) and returns the four
 * mass concentrations. The auto-cleaning interval is left at the stored value (default 7 days, not
 * rewritten). The constructor does no bus access.
 *
 * @param connection plain I²C connection bound to address 0x69
 */
open class Sps30Minimal(protected val connection: Connection) {

    companion object {
        /** Fixed 7-bit I²C address. */
        const val ADDRESS = 0x69

        internal const val PTR_START_MEASUREMENT = 0x0010
        internal const val PTR_STOP_MEASUREMENT = 0x0104
        internal const val PTR_READ_DATA_READY = 0x0202
        internal const val PTR_READ_MEASURED_VALUES = 0x0300
        internal const val PTR_AUTO_CLEANING_INTERVAL = 0x8004
        internal const val PTR_START_FAN_CLEANING = 0x5607
        internal const val PTR_ARTICLE_CODE = 0xD025
        internal const val PTR_SERIAL_NUMBER = 0xD033
        internal const val PTR_RESET = 0xD304

        internal const val MEASUREMENT_MODE = 0x0300   // data bytes 0x03 (mode), 0x00 (dummy)
        internal const val COMMAND_MS = 20L
        internal const val RESET_MS = 100L
        internal const val FAN_CLEANING_MS = 10_000L
        internal const val POLL_MS = 100L
        internal const val POLL_COUNT = 40             // 1 s sampling interval + 3 s margin
        internal const val STRING_WORDS = 16           // 32 characters, 2 per word + CRC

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

    /** Sets the pointer, optionally followed by data words with CRCs. */
    internal fun writePointer(pointer: Int, vararg words: Int) {
        val b = ByteArray(2 + 3 * words.size)
        b[0] = (pointer shr 8).toByte()
        b[1] = pointer.toByte()
        words.forEachIndexed { i, w ->
            b[2 + 3 * i] = (w shr 8).toByte()
            b[3 + 3 * i] = w.toByte()
            b[4 + 3 * i] = crc8(b, 2 + 3 * i, 2).toByte()
        }
        connection.write(b)
    }

    /** Writes a command (pointer + data words) and waits the 20 ms execution time. */
    internal fun command(pointer: Int, vararg words: Int) {
        writePointer(pointer, *words)
        sleep(COMMAND_MS)
    }

    /** Sets the pointer and reads [count] CRC-checked words; returns their data bytes. */
    internal fun readBytes(pointer: Int, count: Int): ByteArray {
        writePointer(pointer)
        val b = connection.read(3 * count)
        if (b == null || b.size != 3 * count) throw Sps30Exception("SPS30 short read")
        val out = ByteArray(2 * count)
        for (i in 0 until count) {
            if (crc8(b, 3 * i, 2) != (b[3 * i + 2].toInt() and 0xFF)) throw Sps30Exception("SPS30 CRC mismatch")
            out[2 * i] = b[3 * i]
            out[2 * i + 1] = b[3 * i + 1]
        }
        return out
    }

    /** Reads a zero-terminated ASCII string (up to 32 characters). */
    internal fun readString(pointer: Int): String {
        val raw = readBytes(pointer, STRING_WORDS)
        val n = raw.indexOf(0.toByte()).let { if (it < 0) raw.size else it }
        return String(raw, 0, n, Charsets.US_ASCII)
    }

    internal fun isReady(): Boolean = readBytes(PTR_READ_DATA_READY, 1)[1].toInt() == 0x01

    /** Polls the data-ready flag every 100 ms (up to 4 s), then reads and converts the ten values. */
    internal fun readValues(): Sps30Measurement {
        var ready = false
        for (i in 0 until POLL_COUNT) {
            if (isReady()) {
                ready = true
                break
            }
            sleep(POLL_MS)
        }
        if (!ready) throw Sps30Exception("SPS30 data-ready timeout (is the measurement started?)")
        val f = ByteBuffer.wrap(readBytes(PTR_READ_MEASURED_VALUES, 20))
        val v = DoubleArray(10) { f.float.toDouble() }
        return Sps30Measurement(Sps30Mass(v[0], v[1], v[2], v[3]), Sps30NumberConcentration(v[4], v[5], v[6], v[7], v[8]), v[9])
    }

    /**
     * Reads the article code (presence check) and starts the measurement (`0x0010`, 20 ms).
     *
     * @throws IOException on a bus error or a CRC mismatch
     */
    @Synchronized
    open fun init() {
        readString(PTR_ARTICLE_CODE)
        command(PTR_START_MEASUREMENT, MEASUREMENT_MODE)
    }

    /**
     * Waits for the next sample and returns the mass concentrations. Polls the data-ready flag
     * (`0x0202`) every 100 ms for up to 4 s (the 1 s sampling interval plus 3 s), then reads
     * `0x0300` (60 bytes, 20 CRCs).
     *
     * @return PM1.0, PM2.5, PM4.0 and PM10 in µg/m³
     * @throws Sps30Exception on a CRC mismatch, a short read or a data-ready timeout
     */
    @Synchronized
    open fun read(): Sps30Mass = readValues().mass
}
