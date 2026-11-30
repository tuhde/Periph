package it.uhde.periph.chips.gas

import it.uhde.periph.connection.Connection

/**
 * SCD41 — full driver: extends [Scd41Minimal] with single values, the data-ready status, standard
 * and low-power periodic modes, single-shot measurements, temperature offset, altitude and ambient
 * pressure compensation, automatic self-calibration, forced recalibration, EEPROM persistence,
 * serial number, self test, factory reset, reinit and raw command access.
 *
 * Idle-only commands (every setter and getter except [setAmbientPressure], plus FRC, persist,
 * serial number, self test, factory reset, reinit and the single-shot measurements) stop a running
 * measurement first (500 ms, the pending sample is lost) and restart it in the same mode afterwards.
 *
 * @param connection plain I²C connection bound to address 0x62
 */
open class Scd41Full(connection: Connection) : Scd41Minimal(connection) {

    private fun <T> idle(op: () -> T): T {
        val previous = mode
        if (previous != MODE_IDLE) stopMode()
        try {
            return op()
        } finally {
            if (previous != MODE_IDLE) startMode(previous)
        }
    }

    private fun writeIdle(cmd: Int, value: Int?, delayMs: Long = CMD_MS) = idle {
        if (value != null) commandArg(cmd, value) else command(cmd)
        sleep(delayMs)
    }

    private fun readIdle(cmd: Int, count: Int = 1, delayMs: Long = CMD_MS): IntArray = idle { readWords(cmd, count, delayMs) }

    /**
     * Waits for a fresh sample and returns the CO₂ concentration.
     *
     * @return CO₂ in ppm
     */
    fun readCo2(): Double = read().co2Ppm

    /**
     * Waits for a fresh sample and returns the temperature.
     *
     * @return temperature in °C (offset applied)
     */
    fun readTemperature(): Double = read().temperatureC

    /**
     * Waits for a fresh sample and returns the relative humidity.
     *
     * @return relative humidity in %RH
     */
    fun readHumidity(): Double = read().humidityRh

    /**
     * Data-ready status (0xE4B8): ready when the 11 low bits are not all 0.
     *
     * @return true when a new measurement can be read
     */
    @Synchronized
    fun dataReady(): Boolean = dataReadyStatus()

    /**
     * Reads the measurement without waiting (0xEC05); call after [dataReady]. Each sample can be
     * read only once.
     *
     * @return CO₂ (ppm), temperature (°C) and humidity (%RH)
     */
    @Synchronized
    fun readMeasurement(): Scd41Measurement = readMeasurementWords()

    /** Starts the standard periodic measurement (0x21B1, a sample every 5 s); a running measurement is stopped first (500 ms). */
    @Synchronized
    fun startPeriodic() {
        if (mode != MODE_IDLE) stopMode()
        startMode(MODE_PERIODIC)
    }

    /** Starts the low-power periodic measurement (0x21AC, about every 30 s); a running measurement is stopped first (500 ms). */
    @Synchronized
    fun startLowPowerPeriodic() {
        if (mode != MODE_IDLE) stopMode()
        startMode(MODE_LOW_POWER)
    }

    /** Stops the periodic measurement (0x3F86) and waits 500 ms. */
    @Synchronized
    fun stopPeriodic() = stopMode()

    /**
     * Single-shot CO₂, temperature and humidity measurement (0x219D, idle only). A running
     * periodic measurement is stopped first (500 ms) and restarted afterwards. Waits 5 s, then
     * reads the measurement. Discard the first two single-shot readings after a power-up.
     *
     * @return the measurement
     * @throws Scd41Exception on a CRC mismatch
     */
    @Synchronized
    fun measureSingleShot(): Scd41Measurement = idle {
        command(CMD_MEASURE_SINGLE_SHOT)
        sleep(SINGLE_SHOT_MS)
        readMeasurementWords()
    }

    /**
     * Single-shot temperature and humidity measurement (0x2196, idle only). A running periodic
     * measurement is stopped first (500 ms) and restarted afterwards. Waits 50 ms, then reads the
     * measurement (the CO₂ word is 0 and is dropped).
     *
     * @return temperature and humidity
     * @throws Scd41Exception on a CRC mismatch
     */
    @Synchronized
    fun measureSingleShotRhtOnly(): Scd41RhtMeasurement {
        val m = idle {
            command(CMD_MEASURE_SINGLE_SHOT_RHT_ONLY)
            sleep(SINGLE_SHOT_RHT_MS)
            readMeasurementWords()
        }
        return Scd41RhtMeasurement(m.temperatureC, m.humidityRh)
    }

    /**
     * Sets the temperature offset (0x241D, idle only); only temperature and humidity are affected.
     * Sent as round(kelvin × 65536 / 175); the chip default is 4 K.
     *
     * @param kelvin offset in K, 0 to about 175
     * @throws IllegalArgumentException if the offset does not fit the 16-bit word
     */
    @Synchronized
    fun setTemperatureOffset(kelvin: Double) {
        require(kelvin >= 0) { "kelvin must be 0..174.99" }
        val value = Math.floor(kelvin * 65536.0 / 175.0 + 0.5).toLong()
        require(value <= 0xFFFF) { "kelvin must be 0..174.99" }
        writeIdle(CMD_SET_TEMPERATURE_OFFSET, value.toInt())
    }

    /**
     * Reads the temperature offset (0x2318, idle only).
     *
     * @return offset in K
     */
    @Synchronized
    fun getTemperatureOffset(): Double = 175.0 * readIdle(CMD_GET_TEMPERATURE_OFFSET)[0] / 65536.0

    /**
     * Sets the sensor altitude (0x2427, idle only).
     *
     * @param metres altitude above sea level, 0–65535 m
     * @throws IllegalArgumentException if metres is out of range
     */
    @Synchronized
    fun setAltitude(metres: Int) {
        require(metres in 0..0xFFFF) { "metres must be 0..65535" }
        writeIdle(CMD_SET_ALTITUDE, metres)
    }

    /**
     * Reads the sensor altitude (0x2322, idle only).
     *
     * @return altitude in m
     */
    @Synchronized
    fun getAltitude(): Int = readIdle(CMD_GET_ALTITUDE)[0]

    /**
     * Sets the ambient pressure (0xE000, allowed during measurement); overrides the altitude
     * compensation until the next power cycle or [reinit]. Sent as round(pressurePa / 100) hPa.
     *
     * @param pressurePa ambient pressure in Pa, 0–6553549
     * @throws IllegalArgumentException if the pressure is out of range
     */
    @Synchronized
    fun setAmbientPressure(pressurePa: Int) {
        require(pressurePa in 0..6553549) { "pressurePa must be 0..6553549" }
        commandArg(CMD_SET_AMBIENT_PRESSURE, (pressurePa + 50) / 100)
        sleep(CMD_MS)
    }

    /**
     * Enables or disables automatic self-calibration (0x2416, idle only).
     *
     * @param enabled true to enable (chip default; needs fresh air at least once a week)
     */
    @Synchronized
    fun setAutoCalibration(enabled: Boolean) = writeIdle(CMD_SET_ASC, if (enabled) 1 else 0)

    /**
     * Reads the automatic self-calibration state (0x2313, idle only).
     *
     * @return true when ASC is enabled
     */
    @Synchronized
    fun getAutoCalibration(): Boolean = readIdle(CMD_GET_ASC)[0] != 0

    /**
     * Performs a forced recalibration (0x362F, idle only, 400 ms) after more than 3 minutes in the
     * target mode at a homogeneous, known concentration.
     *
     * @param ppm reference CO₂ concentration, 0–65535 ppm
     * @return FRC correction in ppm (response word − 0x8000)
     * @throws IllegalArgumentException if ppm is out of range
     * @throws Scd41Exception if the chip reports a failed recalibration (0xFFFF)
     */
    @Synchronized
    fun forceRecalibration(ppm: Int): Int {
        require(ppm in 0..0xFFFF) { "ppm must be 0..65535" }
        val word = idle {
            commandArg(CMD_FORCED_RECALIBRATION, ppm)
            sleep(FRC_MS)
            readResponse(1)[0]
        }
        if (word == 0xFFFF) throw Scd41Exception("SCD41 forced recalibration failed")
        return word - 0x8000
    }

    /** Stores offset, altitude and ASC in the EEPROM (0x3615, idle only, 800 ms); at least 2000 write cycles. */
    @Synchronized
    fun persistSettings() = writeIdle(CMD_PERSIST_SETTINGS, null, PERSIST_MS)

    /**
     * Reads the 48-bit serial number (0x3682, idle only).
     *
     * @return word0 shl 32 or word1 shl 16 or word2
     */
    @Synchronized
    fun serialNumber(): Long {
        val w = readIdle(CMD_SERIAL_NUMBER, 3)
        return (w[0].toLong() shl 32) or (w[1].toLong() shl 16) or w[2].toLong()
    }

    /**
     * Runs the self test (0x3639, idle only, blocks 10 s).
     *
     * @return true when no malfunction was detected
     */
    @Synchronized
    fun selfTest(): Boolean = readIdle(CMD_SELF_TEST, 1, SELF_TEST_MS)[0] == 0

    /** Resets the EEPROM settings and the FRC/ASC history (0x3632, idle only, 1.2 s). */
    @Synchronized
    fun factoryReset() = writeIdle(CMD_FACTORY_RESET, null, FACTORY_RESET_MS)

    /** Reloads the settings from the EEPROM (0x3646, idle only, 20 ms). */
    @Synchronized
    fun reinit() = writeIdle(CMD_REINIT, null, REINIT_MS)

    /**
     * Raw read: writes a 16-bit command, waits 1 ms and reads one CRC-checked word. No idle handling.
     *
     * @param command 16-bit command code
     * @return the response word
     * @throws IllegalArgumentException if command is not 0–0xFFFF
     */
    @Synchronized
    fun readWord(command: Int): Int {
        require(command in 0..0xFFFF) { "command must be 0..0xFFFF" }
        return readWords(command, 1)[0]
    }

    /**
     * Raw write: a 16-bit command with a 16-bit argument and its CRC. No idle handling.
     *
     * @param command 16-bit command code
     * @param value 16-bit argument
     * @throws IllegalArgumentException if command or value is not 0–0xFFFF
     */
    @Synchronized
    fun writeWord(command: Int, value: Int) {
        require(command in 0..0xFFFF && value in 0..0xFFFF) { "command and value must be 0..0xFFFF" }
        commandArg(command, value)
        sleep(CMD_MS)
    }
}
