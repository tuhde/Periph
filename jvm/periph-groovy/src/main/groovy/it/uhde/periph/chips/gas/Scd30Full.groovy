package it.uhde.periph.chips.gas

import groovy.transform.CompileStatic

import it.uhde.periph.connection.Connection

import java.io.IOException

/**
 * SCD30 — full driver: extends {@link Scd30Minimal} with single values, the data-ready status,
 * start/stop with ambient-pressure compensation, the measurement interval, automatic
 * self-calibration, forced recalibration, the temperature offset, altitude compensation, the
 * firmware version, soft reset and raw command access.
 */
@CompileStatic
public class Scd30Full extends Scd30Minimal {

    /**
     * Creates the driver; no bus access.
     *
     * @param connection plain I²C connection bound to {@code 0x61}
     */
    public Scd30Full(Connection connection) {
        super(connection)
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message)
    }

    /**
     * Waits for a fresh sample and returns the CO₂ concentration.
     *
     * @return CO₂ in ppm
     * @throws IOException on a bus error, CRC mismatch or timeout
     */
    public double readCo2() throws IOException { return read().co2Ppm() }

    /**
     * Waits for a fresh sample and returns the temperature.
     *
     * @return temperature in °C (offset applied)
     * @throws IOException on a bus error, CRC mismatch or timeout
     */
    public double readTemperature() throws IOException { return read().temperatureC() }

    /**
     * Waits for a fresh sample and returns the relative humidity.
     *
     * @return relative humidity in %RH
     * @throws IOException on a bus error, CRC mismatch or timeout
     */
    public double readHumidity() throws IOException { return read().humidityRh() }

    /**
     * Data-ready status (0x0202).
     *
     * @return true when a new measurement can be read
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized boolean dataReady() throws IOException { return dataReadyStatus() }

    /**
     * Reads the current measurement without waiting (0x0300); call after {@link #dataReady()}.
     *
     * @return CO₂ (ppm), temperature (°C) and humidity (%RH)
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized Measurement readMeasurement() throws IOException { return readMeasurementWords() }

    /**
     * Starts the continuous measurement (0x0010).
     *
     * @param pressurePa ambient pressure in Pa (70000–140000) for pressure compensation, or 0 to
     *                   disable it; sent as mbar rounded to the nearest 100 Pa
     * @throws IllegalArgumentException for an out-of-range pressure (before any bus traffic)
     * @throws IOException              on a bus error
     */
    public synchronized void start(int pressurePa) throws IOException {
        check(pressurePa == 0 || (pressurePa >= 70000 && pressurePa <= 140000), "pressurePa must be 0 or 70000..140000")
        startMeasurement(pressurePa)
    }

    /**
     * Starts the continuous measurement without pressure compensation.
     *
     * @throws IOException on a bus error
     */
    public void start() throws IOException { start(0) }

    /**
     * Stops the continuous measurement (0x0104).
     *
     * @throws IOException on a bus error
     */
    public synchronized void stop() throws IOException {
        command(CMD_STOP)
        running = false
    }

    /**
     * Sets the measurement interval (0x4600, stored in non-volatile memory).
     *
     * @param seconds interval, 2–1800 s
     * @throws IOException on a bus error
     */
    public synchronized void setInterval(int seconds) throws IOException {
        check(seconds >= 2 && seconds <= 1800, "seconds must be 2..1800")
        commandArg(CMD_INTERVAL, seconds)
        this.@interval = seconds
    }

    /**
     * Reads the measurement interval.
     *
     * @return interval in s
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized int getInterval() throws IOException { return readOne(CMD_INTERVAL) }

    /**
     * Enables or disables automatic self-calibration (0x5306); ASC needs fresh air weekly.
     *
     * @param enabled true to enable
     * @throws IOException on a bus error
     */
    public synchronized void setAutoCalibration(boolean enabled) throws IOException {
        commandArg(CMD_ASC, enabled ? 1 : 0)
    }

    /**
     * Reads the automatic self-calibration state.
     *
     * @return true when ASC is active
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized boolean getAutoCalibration() throws IOException { return readOne(CMD_ASC) == 1 }

    /**
     * Applies a forced recalibration (0x5204) after ≥ 2 minutes at the reference concentration.
     *
     * @param ppm reference CO₂ concentration, 400–2000 ppm
     * @throws IOException on a bus error
     */
    public synchronized void setForcedCalibration(int ppm) throws IOException {
        check(ppm >= 400 && ppm <= 2000, "ppm must be 400..2000")
        commandArg(CMD_FRC, ppm)
    }

    /**
     * Reads the forced recalibration reference value.
     *
     * @return reference CO₂ in ppm (default 400)
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized int getForcedCalibration() throws IOException { return readOne(CMD_FRC) }

    /**
     * Sets the temperature offset for self-heating (0x5403, 0.01 K units).
     *
     * @param kelvin offset 0–655.35 K, rounded to 0.01 K; a positive offset lowers the reported
     *               temperature
     * @throws IOException on a bus error
     */
    public synchronized void setTemperatureOffset(double kelvin) throws IOException {
        check(kelvin >= 0 && Math.floor(kelvin * 100 + 0.5) <= 0xFFFF, "kelvin must be 0..655.35")
        commandArg(CMD_TEMPERATURE_OFFSET, (int) Math.floor(kelvin * 100 + 0.5))
    }

    /**
     * Reads the temperature offset.
     *
     * @return offset in K
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized double getTemperatureOffset() throws IOException {
        return readOne(CMD_TEMPERATURE_OFFSET) / 100.0
    }

    /**
     * Sets the altitude compensation (0x5102); overridden by a non-zero start pressure.
     *
     * @param metres altitude above sea level, 0–65535 m
     * @throws IOException on a bus error
     */
    public synchronized void setAltitude(int metres) throws IOException {
        check(metres >= 0 && metres <= 0xFFFF, "metres must be 0..65535")
        commandArg(CMD_ALTITUDE, metres)
    }

    /**
     * Reads the altitude compensation.
     *
     * @return altitude in m
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized int getAltitude() throws IOException { return readOne(CMD_ALTITUDE) }

    /**
     * Reads the firmware version (0xD100).
     *
     * @return {major, minor}
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized int[] firmwareVersion() throws IOException {
        int w = readOne(CMD_FIRMWARE)
        return [w >> 8, w & 0xFF] as int[]
    }

    /**
     * Restarts the module (0xD304), waits 2 s and restarts a running measurement with the same
     * ambient pressure. Stored settings survive.
     *
     * @throws IOException on a bus error
     */
    public synchronized void softReset() throws IOException {
        command(CMD_SOFT_RESET)
        sleep(resetMs)
        if (running) startMeasurement(pressurePa)
    }

    /**
     * Raw read: writes a 16-bit command, waits 3 ms and reads one CRC-checked word.
     *
     * @param command 16-bit command code
     * @return the response word
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized int readWord(int command) throws IOException {
        check(command >= 0 && command <= 0xFFFF, "command must be 0..0xFFFF")
        return readOne(command)
    }

    /**
     * Raw write: a 16-bit command with a 16-bit argument and its CRC.
     *
     * @param command 16-bit command code
     * @param value   16-bit argument
     * @throws IOException on a bus error
     */
    public synchronized void writeWord(int command, int value) throws IOException {
        check(command >= 0 && command <= 0xFFFF && value >= 0 && value <= 0xFFFF, "command and value must be 0..0xFFFF")
        commandArg(command, value)
    }
}
