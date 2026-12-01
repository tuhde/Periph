package it.uhde.periph.chips.gas;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * SGP30 MOx gas sensor (Sensirion) — minimal interface: {@link #init()} starts the air-quality
 * algorithm, {@link #read()} returns CO₂eq and TVOC.
 *
 * <p>The SGP30 speaks a command protocol on I²C (fixed address {@code 0x58}): a 16-bit command is
 * written MSB first, optionally followed by parameter words each with a CRC-8 (polynomial
 * {@code 0x31}, init {@code 0xFF}); the response is read in a separate transaction after the
 * measurement duration as 16-bit words, each followed by a CRC-8. There is no register file, so
 * the driver uses a plain {@link Connection}.
 *
 * <p>The SGP30 is a 1.8 V device (VDD and VDDH 1.62–1.98 V). Call {@link #read()} once per second
 * (the caller owns the cadence); the first 15 s return 400 ppm / 0 ppb. Chip defaults (not
 * rewritten): humidity compensation with the on-chip default 11.57 g/m³, no baseline restore.
 * The constructor does no bus access.
 */
public class Sgp30Minimal {

    /** SGP30 error: CRC mismatch, short read or a missing general-call connection. */
    public static class Sgp30Exception extends IOException {
        /** @param message description */
        public Sgp30Exception(String message) { super(message); }
    }

    /**
     * One air-quality measurement.
     *
     * @param co2eqPpm CO₂ equivalent, ppm (400–60000)
     * @param tvocPpb  total VOC, ppb (0–60000)
     */
    public record Measurement(int co2eqPpm, int tvocPpb) {}

    /** Fixed 7-bit I²C address. */
    public static final int ADDRESS = 0x58;

    protected static final int CMD_INIT_AIR_QUALITY = 0x2003;
    protected static final int CMD_MEASURE_AIR_QUALITY = 0x2008;
    protected static final int CMD_GET_BASELINE = 0x2015;
    protected static final int CMD_SET_BASELINE = 0x201E;
    protected static final int CMD_SET_HUMIDITY = 0x2061;
    protected static final int CMD_MEASURE_TEST = 0x2032;
    protected static final int CMD_GET_FEATURE_SET = 0x202F;
    protected static final int CMD_MEASURE_RAW = 0x2050;
    protected static final int CMD_GET_SERIAL_ID = 0x3682;
    protected static final int GENERAL_CALL_RESET = 0x06;
    protected static final int SELF_TEST_PASSED = 0xD400;

    protected static final long INIT_MS = 10;
    protected static final long MEASURE_MS = 12;
    protected static final long RAW_MS = 25;
    protected static final long BASELINE_MS = 10;
    protected static final long HUMIDITY_MS = 10;
    protected static final long TEST_MS = 220;
    protected static final long FEATURE_MS = 10;
    protected static final long SERIAL_MS = 1;
    protected static final long RESET_MS = 1;
    protected static final long CMD_MS = 10;

    protected final Connection connection;

    /**
     * Creates the driver; no bus access.
     *
     * @param connection plain I²C connection bound to {@code 0x58}
     */
    public Sgp30Minimal(Connection connection) {
        this.connection = connection;
    }

    /**
     * Sensirion CRC-8 (polynomial 0x31, init 0xFF; {@code crc8({0xBE, 0xEF}, 0, 2) == 0x92}).
     *
     * @param data   bytes
     * @param offset first byte
     * @param length number of bytes
     * @return the CRC
     */
    public static int crc8(byte[] data, int offset, int length) {
        int crc = 0xFF;
        for (int i = offset; i < offset + length; i++) {
            crc ^= data[i] & 0xFF;
            for (int b = 0; b < 8; b++) crc = (crc & 0x80) != 0 ? ((crc << 1) ^ 0x31) & 0xFF : (crc << 1) & 0xFF;
        }
        return crc;
    }

    /**
     * Absolute humidity from relative humidity and temperature:
     * {@code 216.7 × (RH/100 × 6.112 × exp(17.62 T / (243.12 + T))) / (273.15 + T)}.
     *
     * @param humidityRh   relative humidity, %RH
     * @param temperatureC temperature, °C
     * @return absolute humidity, g/m³
     */
    public static double absoluteHumidity(double humidityRh, double temperatureC) {
        double t = temperatureC;
        return 216.7 * (humidityRh / 100.0 * 6.112 * Math.exp(17.62 * t / (243.12 + t))) / (273.15 + t);
    }

    /**
     * Waits {@code ms} milliseconds (overridable in tests).
     *
     * @param ms milliseconds
     * @throws IOException when interrupted
     */
    protected void sleep(long ms) throws IOException {
        if (ms <= 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }

    protected final void command(int cmd, int... words) throws IOException {
        byte[] b = new byte[2 + 3 * words.length];
        b[0] = (byte) (cmd >> 8);
        b[1] = (byte) cmd;
        for (int i = 0; i < words.length; i++) {
            b[2 + 3 * i] = (byte) (words[i] >> 8);
            b[3 + 3 * i] = (byte) words[i];
            b[4 + 3 * i] = (byte) crc8(b, 2 + 3 * i, 2);
        }
        connection.write(b);
    }

    protected final int[] readWords(int cmd, int count, long delayMs) throws IOException {
        command(cmd);
        sleep(delayMs);
        byte[] b = connection.read(3 * count);
        if (b == null || b.length != 3 * count) throw new Sgp30Exception("SGP30 short read");
        int[] words = new int[count];
        for (int i = 0; i < count; i++) {
            if (crc8(b, 3 * i, 2) != (b[3 * i + 2] & 0xFF)) throw new Sgp30Exception("SGP30 CRC mismatch");
            words[i] = ((b[3 * i] & 0xFF) << 8) | (b[3 * i + 1] & 0xFF);
        }
        return words;
    }

    protected final void initAirQualityCommand() throws IOException {
        command(CMD_INIT_AIR_QUALITY);
        sleep(INIT_MS);
    }

    /**
     * Reads the serial ID (presence check) and sends {@code Init_air_quality} (10 ms).
     *
     * @throws IOException on a bus error or a CRC mismatch
     */
    public synchronized void init() throws IOException {
        readWords(CMD_GET_SERIAL_ID, 3, SERIAL_MS);
        initAirQualityCommand();
    }

    /**
     * Measures the air quality ({@code Measure_air_quality}, {@code 0x2008}, 12 ms) and reads
     * CO₂eq and TVOC with both CRCs checked. Call once per second.
     *
     * @return CO₂eq (ppm) and TVOC (ppb)
     * @throws Sgp30Exception on a CRC mismatch or a short read
     * @throws IOException    on a bus error
     */
    public synchronized Measurement read() throws IOException {
        int[] w = readWords(CMD_MEASURE_AIR_QUALITY, 2, MEASURE_MS);
        return new Measurement(w[0], w[1]);
    }
}
