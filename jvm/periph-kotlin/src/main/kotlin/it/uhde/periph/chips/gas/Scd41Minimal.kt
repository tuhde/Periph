package it.uhde.periph.chips.gas

import it.uhde.periph.connection.Connection
import java.io.IOException

/** SCD41 error: CRC mismatch, short read, no new measurement within the timeout, failed FRC. */
class Scd41Exception(message: String) : IOException(message)

/**
 * One SCD41 measurement.
 *
 * @property co2Ppm CO₂ concentration, ppm
 * @property temperatureC temperature, °C (temperature offset applied)
 * @property humidityRh relative humidity, %RH
 */
data class Scd41Measurement(val co2Ppm: Double, val temperatureC: Double, val humidityRh: Double)

/**
 * One SCD41 temperature/humidity-only single-shot measurement ([Scd41Full.measureSingleShotRhtOnly]).
 *
 * @property temperatureC temperature, °C (temperature offset applied)
 * @property humidityRh relative humidity, %RH
 */
data class Scd41RhtMeasurement(val temperatureC: Double, val humidityRh: Double)

/**
 * SCD41 photoacoustic CO₂, temperature and humidity sensor (Sensirion) — minimal driver: [init]
 * starts the periodic measurement, [read] returns the next sample.
 *
 * The SCD41 speaks a command protocol on I²C (fixed address 0x62): a 16-bit command is written MSB
 * first, optionally followed by a 16-bit argument and its CRC-8; a response is read in a separate
 * transaction after the command execution time as 16-bit words, each followed by a CRC-8
 * (polynomial 0x31, init 0xFF). There is no register file, so the driver uses a plain
 * [Connection]. Keep the bus at 100 kHz or below.
 *
 * Chip defaults (not rewritten): a sample every 5 s, temperature offset 4 °C, altitude 0 m,
 * automatic self-calibration on. The constructor does no bus access.
 *
 * @param connection plain I²C connection bound to address 0x62
 */
open class Scd41Minimal(protected val connection: Connection) {

    companion object {
        /** Fixed 7-bit I²C address. */
        const val ADDRESS = 0x62

        internal const val CMD_START_PERIODIC = 0x21B1
        internal const val CMD_READ_MEASUREMENT = 0xEC05
        internal const val CMD_STOP_PERIODIC = 0x3F86
        internal const val CMD_SET_TEMPERATURE_OFFSET = 0x241D
        internal const val CMD_GET_TEMPERATURE_OFFSET = 0x2318
        internal const val CMD_SET_ALTITUDE = 0x2427
        internal const val CMD_GET_ALTITUDE = 0x2322
        internal const val CMD_SET_AMBIENT_PRESSURE = 0xE000
        internal const val CMD_FORCED_RECALIBRATION = 0x362F
        internal const val CMD_SET_ASC = 0x2416
        internal const val CMD_GET_ASC = 0x2313
        internal const val CMD_START_LOW_POWER_PERIODIC = 0x21AC
        internal const val CMD_DATA_READY = 0xE4B8
        internal const val CMD_PERSIST_SETTINGS = 0x3615
        internal const val CMD_SERIAL_NUMBER = 0x3682
        internal const val CMD_SELF_TEST = 0x3639
        internal const val CMD_FACTORY_RESET = 0x3632
        internal const val CMD_REINIT = 0x3646
        internal const val CMD_MEASURE_SINGLE_SHOT = 0x219D
        internal const val CMD_MEASURE_SINGLE_SHOT_RHT_ONLY = 0x2196

        internal const val MODE_IDLE = 0
        internal const val MODE_PERIODIC = 1
        internal const val MODE_LOW_POWER = 2

        internal const val CMD_MS = 1L
        internal const val STOP_MS = 500L
        internal const val FRC_MS = 400L
        internal const val PERSIST_MS = 800L
        internal const val SELF_TEST_MS = 10000L
        internal const val FACTORY_RESET_MS = 1200L
        internal const val REINIT_MS = 20L
        internal const val SINGLE_SHOT_MS = 5000L
        internal const val SINGLE_SHOT_RHT_MS = 50L
        internal const val POLL_MS = 100L
        internal const val TIMEOUT_MS = 6000L
        internal const val TIMEOUT_LOW_POWER_MS = 35000L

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

    internal var mode = MODE_IDLE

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

    /** Monotonic milliseconds (replaceable in tests). */
    internal var clock: () -> Long = { System.nanoTime() / 1_000_000L }

    internal fun sleep(ms: Long) = sleeper(ms)

    internal fun command(cmd: Int) {
        connection.write(byteArrayOf((cmd shr 8).toByte(), cmd.toByte()))
    }

    internal fun commandArg(cmd: Int, arg: Int) {
        val b = byteArrayOf((cmd shr 8).toByte(), cmd.toByte(), (arg shr 8).toByte(), arg.toByte(), 0)
        b[4] = crc8(b, 2, 2).toByte()
        connection.write(b)
    }

    internal fun readResponse(count: Int): IntArray {
        val b = connection.read(3 * count)
        if (b == null || b.size != 3 * count) throw Scd41Exception("SCD41 short read")
        return IntArray(count) { i ->
            if (crc8(b, 3 * i, 2) != (b[3 * i + 2].toInt() and 0xFF)) throw Scd41Exception("SCD41 CRC mismatch")
            ((b[3 * i].toInt() and 0xFF) shl 8) or (b[3 * i + 1].toInt() and 0xFF)
        }
    }

    internal fun readWords(cmd: Int, count: Int, delayMs: Long = CMD_MS): IntArray {
        command(cmd)
        sleep(delayMs)
        return readResponse(count)
    }

    internal fun startMode(newMode: Int) {
        command(if (newMode == MODE_LOW_POWER) CMD_START_LOW_POWER_PERIODIC else CMD_START_PERIODIC)
        mode = newMode
    }

    internal fun stopMode() {
        command(CMD_STOP_PERIODIC)
        sleep(STOP_MS)
        mode = MODE_IDLE
    }

    internal fun dataReadyStatus(): Boolean = (readWords(CMD_DATA_READY, 1)[0] and 0x07FF) != 0

    internal fun readMeasurementWords(): Scd41Measurement {
        val w = readWords(CMD_READ_MEASUREMENT, 3)
        return Scd41Measurement(w[0].toDouble(), -45.0 + 175.0 * w[1] / 65536.0, 100.0 * w[2] / 65536.0)
    }

    /**
     * Stops a running measurement (500 ms), reads the serial number (presence check) and starts the
     * standard periodic measurement (a sample every 5 s).
     *
     * @throws IOException on a bus error or a CRC mismatch
     */
    @Synchronized
    open fun init() {
        mode = MODE_IDLE
        command(CMD_STOP_PERIODIC)
        sleep(STOP_MS)
        readWords(CMD_SERIAL_NUMBER, 3)
        startMode(MODE_PERIODIC)
    }

    /**
     * Waits for the next sample (data-ready polled every 100 ms for up to 6 s, 35 s in low-power
     * periodic mode), reads the 9-byte measurement and verifies all three CRCs.
     *
     * @return CO₂ (ppm), temperature (°C) and humidity (%RH)
     * @throws Scd41Exception on a timeout or a CRC mismatch
     * @throws IOException on a bus error
     */
    @Synchronized
    open fun read(): Scd41Measurement {
        val timeout = if (mode == MODE_LOW_POWER) TIMEOUT_LOW_POWER_MS else TIMEOUT_MS
        val start = clock()
        while (!dataReadyStatus()) {
            if (clock() - start >= timeout) throw Scd41Exception("SCD41 no new measurement within $timeout ms")
            sleep(POLL_MS)
        }
        return readMeasurementWords()
    }
}
