package it.uhde.periph.chips.gas

import it.uhde.periph.connection.Connection

/**
 * SCD30 — full driver: extends [Scd30Minimal] with single values, the data-ready status,
 * start/stop with ambient-pressure compensation, the measurement interval, automatic
 * self-calibration, forced recalibration, the temperature offset, altitude compensation, the
 * firmware version, soft reset and raw command access.
 *
 * @param connection plain I²C connection bound to address 0x61
 */
open class Scd30Full(connection: Connection) : Scd30Minimal(connection) {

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
     * Data-ready status (0x0202).
     *
     * @return true when a new measurement can be read
     */
    @Synchronized
    fun dataReady(): Boolean = dataReadyStatus()

    /**
     * Reads the current measurement without waiting (0x0300); call after [dataReady].
     *
     * @return CO₂ (ppm), temperature (°C) and humidity (%RH)
     */
    @Synchronized
    fun readMeasurement(): Scd30Measurement = readMeasurementWords()

    /**
     * Starts the continuous measurement (0x0010).
     *
     * @param pressurePa ambient pressure in Pa (70000–140000) for pressure compensation, or 0 to
     *   disable it; sent as mbar rounded to the nearest 100 Pa
     * @throws IllegalArgumentException for an out-of-range pressure (before any bus traffic)
     */
    @Synchronized
    @JvmOverloads
    fun start(pressurePa: Int = 0) {
        require(pressurePa == 0 || pressurePa in 70000..140000) { "pressurePa must be 0 or 70000..140000" }
        startMeasurement(pressurePa)
    }

    /** Stops the continuous measurement (0x0104). */
    @Synchronized
    fun stop() {
        command(CMD_STOP)
        running = false
    }

    /**
     * Sets the measurement interval (0x4600, stored in non-volatile memory).
     *
     * @param seconds interval, 2–1800 s
     */
    @Synchronized
    fun setInterval(seconds: Int) {
        require(seconds in 2..1800) { "seconds must be 2..1800" }
        commandArg(CMD_INTERVAL, seconds)
        interval = seconds
    }

    /**
     * Reads the measurement interval.
     *
     * @return interval in s
     */
    @Synchronized
    fun getInterval(): Int = readOne(CMD_INTERVAL)

    /**
     * Enables or disables automatic self-calibration (0x5306); ASC needs fresh air weekly.
     *
     * @param enabled true to enable
     */
    @Synchronized
    fun setAutoCalibration(enabled: Boolean) = commandArg(CMD_ASC, if (enabled) 1 else 0)

    /**
     * Reads the automatic self-calibration state.
     *
     * @return true when ASC is active
     */
    @Synchronized
    fun getAutoCalibration(): Boolean = readOne(CMD_ASC) == 1

    /**
     * Applies a forced recalibration (0x5204) after ≥ 2 minutes at the reference concentration.
     *
     * @param ppm reference CO₂ concentration, 400–2000 ppm
     */
    @Synchronized
    fun setForcedCalibration(ppm: Int) {
        require(ppm in 400..2000) { "ppm must be 400..2000" }
        commandArg(CMD_FRC, ppm)
    }

    /**
     * Reads the forced recalibration reference value.
     *
     * @return reference CO₂ in ppm (default 400)
     */
    @Synchronized
    fun getForcedCalibration(): Int = readOne(CMD_FRC)

    /**
     * Sets the temperature offset for self-heating (0x5403, 0.01 K units).
     *
     * @param kelvin offset 0–655.35 K, rounded to 0.01 K; a positive offset lowers the reported
     *   temperature
     */
    @Synchronized
    fun setTemperatureOffset(kelvin: Double) {
        require(kelvin >= 0 && Math.floor(kelvin * 100 + 0.5) <= 0xFFFF) { "kelvin must be 0..655.35" }
        commandArg(CMD_TEMPERATURE_OFFSET, Math.floor(kelvin * 100 + 0.5).toInt())
    }

    /**
     * Reads the temperature offset.
     *
     * @return offset in K
     */
    @Synchronized
    fun getTemperatureOffset(): Double = readOne(CMD_TEMPERATURE_OFFSET) / 100.0

    /**
     * Sets the altitude compensation (0x5102); overridden by a non-zero start pressure.
     *
     * @param metres altitude above sea level, 0–65535 m
     */
    @Synchronized
    fun setAltitude(metres: Int) {
        require(metres in 0..0xFFFF) { "metres must be 0..65535" }
        commandArg(CMD_ALTITUDE, metres)
    }

    /**
     * Reads the altitude compensation.
     *
     * @return altitude in m
     */
    @Synchronized
    fun getAltitude(): Int = readOne(CMD_ALTITUDE)

    /**
     * Reads the firmware version (0xD100).
     *
     * @return (major, minor)
     */
    @Synchronized
    fun firmwareVersion(): Pair<Int, Int> {
        val w = readOne(CMD_FIRMWARE)
        return Pair(w shr 8, w and 0xFF)
    }

    /**
     * Restarts the module (0xD304), waits 2 s and restarts a running measurement with the same
     * ambient pressure. Stored settings survive.
     */
    @Synchronized
    fun softReset() {
        command(CMD_SOFT_RESET)
        sleep(resetMs)
        if (running) startMeasurement(pressurePa)
    }

    /**
     * Raw read: writes a 16-bit command, waits 3 ms and reads one CRC-checked word.
     *
     * @param command 16-bit command code
     * @return the response word
     */
    @Synchronized
    fun readWord(command: Int): Int {
        require(command in 0..0xFFFF) { "command must be 0..0xFFFF" }
        return readOne(command)
    }

    /**
     * Raw write: a 16-bit command with a 16-bit argument and its CRC.
     *
     * @param command 16-bit command code
     * @param value 16-bit argument
     */
    @Synchronized
    fun writeWord(command: Int, value: Int) {
        require(command in 0..0xFFFF && value in 0..0xFFFF) { "command and value must be 0..0xFFFF" }
        commandArg(command, value)
    }
}
