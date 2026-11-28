package it.uhde.periph.chips.gas

import it.uhde.periph.connection.Connection
import java.io.IOException

/** SCD30 data error: CRC mismatch, short read or no new measurement within the timeout. */
class Scd30Exception(message: String) : IOException(message)

/**
 * One SCD30 measurement.
 *
 * @property co2Ppm CO₂ concentration, ppm
 * @property temperatureC temperature, °C (temperature offset applied)
 * @property humidityRh relative humidity, %RH
 */
data class Scd30Measurement(val co2Ppm: Double, val temperatureC: Double, val humidityRh: Double)

/**
 * SCD30 NDIR CO₂, temperature and humidity sensor module (Sensirion) — minimal driver: [init]
 * starts the continuous measurement, [read] returns the next sample.
 *
 * The SCD30 speaks a command protocol on I²C (fixed address 0x61): a 16-bit command is written MSB
 * first, optionally followed by a 16-bit argument and its CRC-8; a response is read in a separate
 * transaction at least 3 ms later as 16-bit words, each followed by a CRC-8 (polynomial 0x31, init
 * 0xFF). There is no register file, so the driver uses a plain [Connection]. The module stretches
 * SCL for up to about 150 ms; the I²C master must support clock stretching.
 *
 * Module defaults: interval 2 s, ASC off, no altitude or pressure compensation, temperature offset
 * 0. Settings stored in the module are never rewritten by [init]. The constructor does no bus
 * access.
 *
 * @param connection plain I²C connection bound to address 0x61
 */
open class Scd30Minimal(protected val connection: Connection) {

    companion object {
        /** Fixed 7-bit I²C address. */
        const val ADDRESS = 0x61

        internal const val CMD_START = 0x0010
        internal const val CMD_STOP = 0x0104
        internal const val CMD_INTERVAL = 0x4600
        internal const val CMD_DATA_READY = 0x0202
        internal const val CMD_READ_MEASUREMENT = 0x0300
        internal const val CMD_ASC = 0x5306
        internal const val CMD_FRC = 0x5204
        internal const val CMD_TEMPERATURE_OFFSET = 0x5403
        internal const val CMD_ALTITUDE = 0x5102
        internal const val CMD_FIRMWARE = 0xD100
        internal const val CMD_SOFT_RESET = 0xD304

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

    internal var interval = 2
    internal var pressurePa = 0
    internal var running = false
    internal var readDelayMs = 3L
    internal var pollMs = 100L
    internal var marginMs = 1000L
    internal var resetMs = 2000L

    internal fun sleep(ms: Long) {
        if (ms > 0) Thread.sleep(ms)
    }

    internal fun command(cmd: Int) = connection.write(byteArrayOf((cmd shr 8).toByte(), cmd.toByte()))

    internal fun commandArg(cmd: Int, arg: Int) {
        val b = byteArrayOf((cmd shr 8).toByte(), cmd.toByte(), (arg shr 8).toByte(), arg.toByte(), 0)
        b[4] = crc8(b, 2, 2).toByte()
        connection.write(b)
    }

    internal fun readWords(cmd: Int, count: Int): IntArray {
        command(cmd)
        sleep(readDelayMs)
        val b = connection.read(3 * count)
        if (b.size != 3 * count) throw Scd30Exception("SCD30 short read")
        return IntArray(count) { i ->
            if (crc8(b, 3 * i, 2) != (b[3 * i + 2].toInt() and 0xFF)) throw Scd30Exception("SCD30 CRC mismatch")
            ((b[3 * i].toInt() and 0xFF) shl 8) or (b[3 * i + 1].toInt() and 0xFF)
        }
    }

    internal fun readOne(cmd: Int): Int = readWords(cmd, 1)[0]

    internal fun startMeasurement(pressurePa: Int) {
        commandArg(CMD_START, if (pressurePa == 0) 0 else (pressurePa + 50) / 100)
        this.pressurePa = pressurePa
        running = true
    }

    internal fun dataReadyStatus(): Boolean = readOne(CMD_DATA_READY) == 1

    internal fun readMeasurementWords(): Scd30Measurement {
        val w = readWords(CMD_READ_MEASUREMENT, 6)
        fun f(hi: Int, lo: Int) = java.lang.Float.intBitsToFloat((hi shl 16) or lo).toDouble()
        return Scd30Measurement(f(w[0], w[1]), f(w[2], w[3]), f(w[4], w[5]))
    }

    /**
     * Reads the firmware version (presence check) and the stored interval, then starts the
     * continuous measurement without pressure compensation.
     *
     * @throws IOException on a bus error or a CRC mismatch
     */
    @Synchronized
    fun init() {
        readOne(CMD_FIRMWARE)
        val iv = readOne(CMD_INTERVAL)
        interval = if (iv in 2..1800) iv else 2
        startMeasurement(0)
    }

    /**
     * Waits for the next sample (data-ready polled every 100 ms for up to the interval plus 1 s),
     * reads the 18-byte measurement and verifies all six CRCs.
     *
     * @return CO₂ (ppm), temperature (°C) and humidity (%RH)
     * @throws Scd30Exception on a timeout or a CRC mismatch
     */
    @Synchronized
    fun read(): Scd30Measurement {
        val deadline = System.currentTimeMillis() + interval * 1000L + marginMs
        while (!dataReadyStatus()) {
            if (System.currentTimeMillis() >= deadline) throw Scd30Exception("SCD30 no new measurement")
            sleep(pollMs)
        }
        return readMeasurementWords()
    }
}
