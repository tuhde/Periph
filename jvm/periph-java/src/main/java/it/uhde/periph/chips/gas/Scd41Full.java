package it.uhde.periph.chips.gas;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * SCD41 — full driver: extends {@link Scd41Minimal} with single values, the data-ready status,
 * standard and low-power periodic modes, single-shot measurements, temperature offset, altitude
 * and ambient pressure compensation, automatic self-calibration, forced recalibration, EEPROM
 * persistence, serial number, self test, factory reset, reinit and raw command access.
 *
 * <p>Idle-only commands (every setter and getter except {@link #setAmbientPressure(int)}, plus
 * FRC, persist, serial number, self test, factory reset, reinit and the single-shot
 * measurements) stop a running measurement first (500 ms, the pending sample is lost) and restart it in the same mode afterwards.
 */
public class Scd41Full extends Scd41Minimal {

    /**
     * One temperature/humidity-only single-shot measurement ({@link #measureSingleShotRhtOnly()}).
     *
     * @param temperatureC temperature, °C (temperature offset applied)
     * @param humidityRh   relative humidity, %RH
     */
    public record RhtMeasurement(double temperatureC, double humidityRh) {}

    /**
     * Creates the driver; no bus access.
     *
     * @param connection plain I²C connection bound to {@code 0x62}
     */
    public Scd41Full(Connection connection) {
        super(connection);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }

    @FunctionalInterface
    private interface Op<T> {
        T run() throws IOException;
    }

    private <T> T idle(Op<T> op) throws IOException {
        int previous = mode;
        if (previous != MODE_IDLE) stopMode();
        try {
            return op.run();
        } finally {
            if (previous != MODE_IDLE) startMode(previous);
        }
    }

    private void writeIdle(int cmd, Integer value, long delayMs) throws IOException {
        idle(() -> {
            if (value != null) commandArg(cmd, value);
            else command(cmd);
            sleep(delayMs);
            return null;
        });
    }

    private int[] readIdle(int cmd, int count, long delayMs) throws IOException {
        return idle(() -> readWords(cmd, count, delayMs));
    }

    /**
     * Waits for a fresh sample and returns the CO₂ concentration.
     *
     * @return CO₂ in ppm
     * @throws IOException on a bus error, CRC mismatch or timeout
     */
    public double readCo2() throws IOException { return read().co2Ppm(); }

    /**
     * Waits for a fresh sample and returns the temperature.
     *
     * @return temperature in °C (offset applied)
     * @throws IOException on a bus error, CRC mismatch or timeout
     */
    public double readTemperature() throws IOException { return read().temperatureC(); }

    /**
     * Waits for a fresh sample and returns the relative humidity.
     *
     * @return relative humidity in %RH
     * @throws IOException on a bus error, CRC mismatch or timeout
     */
    public double readHumidity() throws IOException { return read().humidityRh(); }

    /**
     * Data-ready status (0xE4B8): ready when the 11 low bits are not all 0.
     *
     * @return true when a new measurement can be read
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized boolean dataReady() throws IOException { return dataReadyStatus(); }

    /**
     * Reads the measurement without waiting (0xEC05); call after {@link #dataReady()}. Each sample
     * can be read only once.
     *
     * @return CO₂ (ppm), temperature (°C) and humidity (%RH)
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized Measurement readMeasurement() throws IOException { return readMeasurementWords(); }

    /**
     * Starts the standard periodic measurement (0x21B1, a sample every 5 s); a running
     * measurement is stopped first (500 ms).
     *
     * @throws IOException on a bus error
     */
    public synchronized void startPeriodic() throws IOException {
        if (mode != MODE_IDLE) stopMode();
        startMode(MODE_PERIODIC);
    }

    /**
     * Starts the low-power periodic measurement (0x21AC, about every 30 s); a running measurement
     * is stopped first (500 ms).
     *
     * @throws IOException on a bus error
     */
    public synchronized void startLowPowerPeriodic() throws IOException {
        if (mode != MODE_IDLE) stopMode();
        startMode(MODE_LOW_POWER);
    }

    /**
     * Stops the periodic measurement (0x3F86) and waits 500 ms.
     *
     * @throws IOException on a bus error
     */
    public synchronized void stopPeriodic() throws IOException { stopMode(); }

    /**
     * Single-shot CO₂, temperature and humidity measurement (0x219D, idle only). A running
     * periodic measurement is stopped first (500 ms) and restarted afterwards. Waits 5 s, then
     * reads the measurement. Discard the first two single-shot readings after a power-up.
     *
     * @return the measurement
     * @throws IOException on a bus error or a CRC mismatch ({@link Scd41Exception})
     */
    public synchronized Measurement measureSingleShot() throws IOException {
        return idle(() -> {
            command(CMD_MEASURE_SINGLE_SHOT);
            sleep(SINGLE_SHOT_MS);
            return readMeasurementWords();
        });
    }

    /**
     * Single-shot temperature and humidity measurement (0x2196, idle only). A running periodic
     * measurement is stopped first (500 ms) and restarted afterwards. Waits 50 ms, then reads the
     * measurement (the CO₂ word is 0 and is dropped).
     *
     * @return temperature and humidity
     * @throws IOException on a bus error or a CRC mismatch ({@link Scd41Exception})
     */
    public synchronized RhtMeasurement measureSingleShotRhtOnly() throws IOException {
        Measurement m = idle(() -> {
            command(CMD_MEASURE_SINGLE_SHOT_RHT_ONLY);
            sleep(SINGLE_SHOT_RHT_MS);
            return readMeasurementWords();
        });
        return new RhtMeasurement(m.temperatureC(), m.humidityRh());
    }

    /**
     * Sets the temperature offset (0x241D, idle only); only temperature and humidity are affected.
     * Sent as round(kelvin × 65536 / 175); the chip default is 4 K.
     *
     * @param kelvin offset in K, 0 to about 175
     * @throws IllegalArgumentException if the offset does not fit the 16-bit word
     * @throws IOException              on a bus error
     */
    public synchronized void setTemperatureOffset(double kelvin) throws IOException {
        check(kelvin >= 0, "kelvin must be 0..174.99");
        long value = (long) Math.floor(kelvin * 65536.0 / 175.0 + 0.5);
        check(value <= 0xFFFF, "kelvin must be 0..174.99");
        writeIdle(CMD_SET_TEMPERATURE_OFFSET, (int) value, CMD_MS);
    }

    /**
     * Reads the temperature offset (0x2318, idle only).
     *
     * @return offset in K
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized double getTemperatureOffset() throws IOException {
        return 175.0 * readIdle(CMD_GET_TEMPERATURE_OFFSET, 1, CMD_MS)[0] / 65536.0;
    }

    /**
     * Sets the sensor altitude (0x2427, idle only).
     *
     * @param metres altitude above sea level, 0–65535 m
     * @throws IllegalArgumentException if metres is out of range
     * @throws IOException              on a bus error
     */
    public synchronized void setAltitude(int metres) throws IOException {
        check(metres >= 0 && metres <= 0xFFFF, "metres must be 0..65535");
        writeIdle(CMD_SET_ALTITUDE, metres, CMD_MS);
    }

    /**
     * Reads the sensor altitude (0x2322, idle only).
     *
     * @return altitude in m
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized int getAltitude() throws IOException {
        return readIdle(CMD_GET_ALTITUDE, 1, CMD_MS)[0];
    }

    /**
     * Sets the ambient pressure (0xE000, allowed during measurement); overrides the altitude
     * compensation until the next power cycle or {@link #reinit()}. Sent as
     * round(pressurePa / 100) hPa.
     *
     * @param pressurePa ambient pressure in Pa, 0–6553549
     * @throws IllegalArgumentException if the pressure is out of range
     * @throws IOException              on a bus error
     */
    public synchronized void setAmbientPressure(int pressurePa) throws IOException {
        check(pressurePa >= 0 && pressurePa <= 6553549, "pressurePa must be 0..6553549");
        commandArg(CMD_SET_AMBIENT_PRESSURE, (pressurePa + 50) / 100);
        sleep(CMD_MS);
    }

    /**
     * Enables or disables automatic self-calibration (0x2416, idle only).
     *
     * @param enabled true to enable (chip default; needs fresh air at least once a week)
     * @throws IOException on a bus error
     */
    public synchronized void setAutoCalibration(boolean enabled) throws IOException {
        writeIdle(CMD_SET_ASC, enabled ? 1 : 0, CMD_MS);
    }

    /**
     * Reads the automatic self-calibration state (0x2313, idle only).
     *
     * @return true when ASC is enabled
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized boolean getAutoCalibration() throws IOException {
        return readIdle(CMD_GET_ASC, 1, CMD_MS)[0] != 0;
    }

    /**
     * Performs a forced recalibration (0x362F, idle only, 400 ms) after more than 3 minutes in the
     * target mode at a homogeneous, known concentration.
     *
     * @param ppm reference CO₂ concentration, 0–65535 ppm
     * @return FRC correction in ppm (response word − 0x8000)
     * @throws IllegalArgumentException if ppm is out of range
     * @throws Scd41Exception           if the chip reports a failed recalibration (0xFFFF)
     * @throws IOException              on a bus error or CRC mismatch
     */
    public synchronized int forceRecalibration(int ppm) throws IOException {
        check(ppm >= 0 && ppm <= 0xFFFF, "ppm must be 0..65535");
        int word = idle(() -> {
            commandArg(CMD_FORCED_RECALIBRATION, ppm);
            sleep(FRC_MS);
            return readResponse(1)[0];
        });
        if (word == 0xFFFF) throw new Scd41Exception("SCD41 forced recalibration failed");
        return word - 0x8000;
    }

    /**
     * Stores offset, altitude and ASC in the EEPROM (0x3615, idle only, 800 ms); the EEPROM
     * endures at least 2000 write cycles.
     *
     * @throws IOException on a bus error
     */
    public synchronized void persistSettings() throws IOException {
        writeIdle(CMD_PERSIST_SETTINGS, null, PERSIST_MS);
    }

    /**
     * Reads the 48-bit serial number (0x3682, idle only).
     *
     * @return word0 &lt;&lt; 32 | word1 &lt;&lt; 16 | word2
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized long serialNumber() throws IOException {
        int[] w = readIdle(CMD_SERIAL_NUMBER, 3, CMD_MS);
        return ((long) w[0] << 32) | ((long) w[1] << 16) | w[2];
    }

    /**
     * Runs the self test (0x3639, idle only, blocks 10 s).
     *
     * @return true when no malfunction was detected
     * @throws IOException on a bus error or CRC mismatch
     */
    public synchronized boolean selfTest() throws IOException {
        return readIdle(CMD_SELF_TEST, 1, SELF_TEST_MS)[0] == 0;
    }

    /**
     * Resets the EEPROM settings and the FRC/ASC history (0x3632, idle only, 1.2 s).
     *
     * @throws IOException on a bus error
     */
    public synchronized void factoryReset() throws IOException {
        writeIdle(CMD_FACTORY_RESET, null, FACTORY_RESET_MS);
    }

    /**
     * Reloads the settings from the EEPROM (0x3646, idle only, 20 ms).
     *
     * @throws IOException on a bus error
     */
    public synchronized void reinit() throws IOException {
        writeIdle(CMD_REINIT, null, REINIT_MS);
    }

    /**
     * Raw read: writes a 16-bit command, waits 1 ms and reads one CRC-checked word. No idle
     * handling.
     *
     * @param command 16-bit command code
     * @return the response word
     * @throws IllegalArgumentException if command is not 0–0xFFFF
     * @throws IOException              on a bus error or CRC mismatch
     */
    public synchronized int readWord(int command) throws IOException {
        check(command >= 0 && command <= 0xFFFF, "command must be 0..0xFFFF");
        return readWords(command, 1, CMD_MS)[0];
    }

    /**
     * Raw write: a 16-bit command with a 16-bit argument and its CRC. No idle handling.
     *
     * @param command 16-bit command code
     * @param value   16-bit argument
     * @throws IllegalArgumentException if command or value is not 0–0xFFFF
     * @throws IOException              on a bus error
     */
    public synchronized void writeWord(int command, int value) throws IOException {
        check(command >= 0 && command <= 0xFFFF && value >= 0 && value <= 0xFFFF, "command and value must be 0..0xFFFF");
        commandArg(command, value);
        sleep(CMD_MS);
    }
}
