package it.uhde.periph.chips.gas

import it.uhde.periph.connection.Connection

/**
 * SGP40 — full driver: extends [Sgp40Minimal] with raw and index reads that take live
 * humidity/temperature, algorithm reset, stored compensation, the self-test, heater off, the
 * serial number, the general-call soft reset and raw command access.
 *
 * @param connection plain I²C connection bound to address 0x59
 */
open class Sgp40Full(connection: Connection) : Sgp40Minimal(connection) {

    /**
     * Reads one raw `SRAW_VOC` signal (`0x260F`, 30 ms) with the stored compensation (default
     * 50 %RH / 25 °C). The Gas Index Algorithm is not advanced.
     *
     * @return raw ticks (0–65535)
     */
    @Synchronized
    fun readRaw(): Int = measureRaw(rhTicks, tTicks)

    /**
     * Reads one raw signal with live humidity and temperature for this measurement only. The
     * algorithm is not advanced.
     *
     * @param humidityRh relative humidity, %RH (0–100)
     * @param temperatureC temperature, °C (-45–130)
     * @return raw ticks (0–65535)
     */
    @Synchronized
    fun readRaw(humidityRh: Double, temperatureC: Double): Int {
        val t = compensationTicks(humidityRh, temperatureC)
        return measureRaw(t[0], t[1])
    }

    /**
     * Reads one raw sample with the stored compensation and returns the VOC Index (advances the
     * algorithm once).
     *
     * @return VOC Index — 0 during the initial blackout, otherwise 1–500
     */
    @Synchronized
    fun readVocIndex(): Int = algorithm.process(measureRaw(rhTicks, tTicks))

    /**
     * Reads one raw sample with live humidity and temperature and returns the VOC Index (advances
     * the algorithm once).
     *
     * @param humidityRh relative humidity, %RH (0–100)
     * @param temperatureC temperature, °C (-45–130)
     * @return VOC Index — 0 during the initial blackout, otherwise 1–500
     */
    @Synchronized
    fun readVocIndex(humidityRh: Double, temperatureC: Double): Int = algorithm.process(readRaw(humidityRh, temperatureC))

    /** Re-initialises the Gas Index Algorithm (drops the learned baseline; the blackout restarts). */
    @Synchronized
    fun resetAlgorithm() = algorithm.reset()

    /**
     * Stores the compensation used by later `read`, `readRaw` and `readVocIndex` calls.
     *
     * @param humidityRh relative humidity, %RH (0–100)
     * @param temperatureC temperature, °C (-45–130)
     */
    @Synchronized
    fun setCompensation(humidityRh: Double, temperatureC: Double) {
        val t = compensationTicks(humidityRh, temperatureC)
        rhTicks = t[0]
        tTicks = t[1]
    }

    /** Restores the default compensation (50 %RH, 25 °C). */
    @Synchronized
    fun clearCompensation() {
        rhTicks = DEFAULT_RH_TICKS
        tTicks = DEFAULT_T_TICKS
    }

    /**
     * Runs the hotplate/MOX self-test (`0x280E`, 320 ms).
     *
     * @return true if the result byte is `0xD4` (all tests passed)
     */
    @Synchronized
    fun selfTest(): Boolean = (readWords(CMD_SELF_TEST, 1, SELF_TEST_MS)[0] shr 8) == SELF_TEST_PASSED

    /** Turns the hotplate off (`0x3615`); the next measurement restarts it (allow warm-up). */
    @Synchronized
    fun heaterOff() {
        command(CMD_HEATER_OFF)
        sleep(SHORT_MS)
    }

    /**
     * Reads the 48-bit serial number (`0x3682`).
     *
     * @return `word0 << 32 | word1 << 16 | word2`
     */
    @Synchronized
    fun serialNumber(): Long {
        val w = readWords(CMD_GET_SERIAL_NUMBER, 3, SHORT_MS)
        return (w[0].toLong() shl 32) or (w[1].toLong() shl 16) or w[2].toLong()
    }

    /**
     * Sends the general-call soft reset (`0x06` to address 0x00), waits 1 ms and clears the
     * algorithm state. The reset reaches every device on the bus that supports the general call —
     * use a dedicated bus.
     *
     * @param generalCall plain connection bound to I²C address 0x00
     * @throws Sgp40Exception if no general-call connection is given
     */
    @Synchronized
    fun softReset(generalCall: Connection?) {
        if (generalCall == null) throw Sgp40Exception("SGP40 soft reset needs a connection bound to address 0x00")
        generalCall.write(byteArrayOf(GENERAL_CALL_RESET.toByte()))
        sleep(RESET_MS)
        algorithm.reset()
    }

    /**
     * Raw read: writes a 16-bit command, waits 30 ms and reads one CRC-checked word.
     *
     * @param command 16-bit command code
     * @return the response word
     */
    @Synchronized
    fun readWord(command: Int): Int {
        require(command in 0..0xFFFF) { "command must be 0..0xFFFF" }
        return readWords(command, 1, MEASURE_MS)[0]
    }

    /**
     * Raw write: a 16-bit command followed by parameter words, each with its CRC appended by the
     * driver; waits 1 ms.
     *
     * @param command 16-bit command code
     * @param data parameter bytes without CRCs, an even number (at most 8)
     */
    @Synchronized
    fun writeCommand(command: Int, data: ByteArray = ByteArray(0)) {
        require(command in 0..0xFFFF) { "command must be 0..0xFFFF" }
        require(data.size % 2 == 0 && data.size <= 8) { "data must hold 0..4 whole 16-bit words" }
        val words = IntArray(data.size / 2) { ((data[2 * it].toInt() and 0xFF) shl 8) or (data[2 * it + 1].toInt() and 0xFF) }
        command(command, *words)
        sleep(SHORT_MS)
    }
}
