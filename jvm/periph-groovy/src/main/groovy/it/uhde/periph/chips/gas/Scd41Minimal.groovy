package it.uhde.periph.chips.gas

import groovy.transform.CompileStatic

import it.uhde.periph.connection.Connection

import java.io.IOException

/**
 * SCD41 photoacoustic CO₂, temperature and humidity sensor (Sensirion) — minimal interface:
 * {@link #init()} starts the periodic measurement, {@link #read()} returns the next sample.
 *
 * <p>The SCD41 speaks a command protocol on I²C (fixed address {@code 0x62}): a 16-bit command is
 * written MSB first, optionally followed by a 16-bit argument and its CRC-8; a response is read in
 * a separate transaction after the command execution time as 16-bit words, each followed by a
 * CRC-8 (polynomial {@code 0x31}, init {@code 0xFF}). There is no register file, so the driver
 * uses a plain {@link Connection}. Keep the bus at 100 kHz or below.
 *
 * <p>Chip defaults (not rewritten): a sample every 5 s, temperature offset 4 °C, altitude 0 m,
 * automatic self-calibration on. The constructor does no bus access.
 */
@CompileStatic
public class Scd41Minimal {

    /** SCD41 error: CRC mismatch, short read, no new measurement within the timeout, failed FRC. */
    public static class Scd41Exception extends IOException {
        /** @param message description */
        public Scd41Exception(String message) { super(message) }
    }

    /**
     * One measurement.
     *
     * @param co2Ppm       CO₂ concentration, ppm
     * @param temperatureC temperature, °C (temperature offset applied)
     * @param humidityRh   relative humidity, %RH
     */
    static record Measurement(double co2Ppm, double temperatureC, double humidityRh) {}

    /** Fixed 7-bit I²C address. */
    public static final int ADDRESS = 0x62

    protected static final int CMD_START_PERIODIC = 0x21B1
    protected static final int CMD_READ_MEASUREMENT = 0xEC05
    protected static final int CMD_STOP_PERIODIC = 0x3F86
    protected static final int CMD_SET_TEMPERATURE_OFFSET = 0x241D
    protected static final int CMD_GET_TEMPERATURE_OFFSET = 0x2318
    protected static final int CMD_SET_ALTITUDE = 0x2427
    protected static final int CMD_GET_ALTITUDE = 0x2322
    protected static final int CMD_SET_AMBIENT_PRESSURE = 0xE000
    protected static final int CMD_FORCED_RECALIBRATION = 0x362F
    protected static final int CMD_SET_ASC = 0x2416
    protected static final int CMD_GET_ASC = 0x2313
    protected static final int CMD_START_LOW_POWER_PERIODIC = 0x21AC
    protected static final int CMD_DATA_READY = 0xE4B8
    protected static final int CMD_PERSIST_SETTINGS = 0x3615
    protected static final int CMD_SERIAL_NUMBER = 0x3682
    protected static final int CMD_SELF_TEST = 0x3639
    protected static final int CMD_FACTORY_RESET = 0x3632
    protected static final int CMD_REINIT = 0x3646
    protected static final int CMD_MEASURE_SINGLE_SHOT = 0x219D
    protected static final int CMD_MEASURE_SINGLE_SHOT_RHT_ONLY = 0x2196

    protected static final int MODE_IDLE = 0
    protected static final int MODE_PERIODIC = 1
    protected static final int MODE_LOW_POWER = 2

    protected static final long CMD_MS = 1
    protected static final long STOP_MS = 500
    protected static final long FRC_MS = 400
    protected static final long PERSIST_MS = 800
    protected static final long SELF_TEST_MS = 10000
    protected static final long FACTORY_RESET_MS = 1200
    protected static final long REINIT_MS = 20
    protected static final long SINGLE_SHOT_MS = 5000
    protected static final long SINGLE_SHOT_RHT_MS = 50
    protected static final long POLL_MS = 100
    protected static final long TIMEOUT_MS = 6000
    protected static final long TIMEOUT_LOW_POWER_MS = 35000

    protected final Connection connection
    protected int mode = MODE_IDLE

    /**
     * Creates the driver; no bus access.
     *
     * @param connection plain I²C connection bound to {@code 0x62}
     */
    public Scd41Minimal(Connection connection) {
        this.connection = connection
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
        int crc = 0xFF
        for (int i = offset; i < offset + length; i++) {
            crc ^= data[i] & 0xFF
            for (int b = 0; b < 8; b++) crc = (crc & 0x80) != 0 ? ((crc << 1) ^ 0x31) & 0xFF : (crc << 1) & 0xFF
        }
        return crc
    }

    /**
     * Waits {@code ms} milliseconds (overridable in tests).
     *
     * @param ms milliseconds
     * @throws IOException when interrupted
     */
    protected void delayMs(long ms) throws IOException {
        if (ms <= 0) return
        try {
            Thread.sleep(ms)
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
            throw new IOException("interrupted", e)
        }
    }

    /**
     * Monotonic milliseconds (overridable in tests).
     *
     * @return milliseconds
     */
    protected long nowMs() {
        return System.nanoTime().intdiv(1_000_000L) as long
    }

    protected final void command(int cmd) throws IOException {
        connection.write([(byte) (cmd >> 8), (byte) cmd] as byte[])
    }

    protected final void commandArg(int cmd, int arg) throws IOException {
        byte[] b = [(byte) (cmd >> 8), (byte) cmd, (byte) (arg >> 8), (byte) arg, (byte) 0] as byte[]
        b[4] = (byte) crc8(b, 2, 2)
        connection.write(b)
    }

    protected final int[] readResponse(int count) throws IOException {
        byte[] b = connection.read(3 * count)
        if (b == null || b.length != 3 * count) throw new Scd41Exception("SCD41 short read")
        int[] words = new int[count]
        for (int i = 0; i < count; i++) {
            if (crc8(b, 3 * i, 2) != (b[3 * i + 2] & 0xFF)) throw new Scd41Exception("SCD41 CRC mismatch")
            words[i] = ((b[3 * i] & 0xFF) << 8) | (b[3 * i + 1] & 0xFF)
        }
        return words
    }

    protected final int[] readWords(int cmd, int count, long waitMs) throws IOException {
        command(cmd)
        delayMs(waitMs)
        return readResponse(count)
    }

    protected final void startMode(int newMode) throws IOException {
        command(newMode == MODE_LOW_POWER ? CMD_START_LOW_POWER_PERIODIC : CMD_START_PERIODIC)
        mode = newMode
    }

    protected final void stopMode() throws IOException {
        command(CMD_STOP_PERIODIC)
        delayMs(STOP_MS)
        mode = MODE_IDLE
    }

    protected final boolean dataReadyStatus() throws IOException {
        return (readWords(CMD_DATA_READY, 1, CMD_MS)[0] & 0x07FF) != 0
    }

    protected final Measurement readMeasurementWords() throws IOException {
        int[] w = readWords(CMD_READ_MEASUREMENT, 3, CMD_MS)
        return new Measurement((double) w[0], -45.0d + 175.0d * w[1] / 65536.0d, 100.0d * w[2] / 65536.0d)
    }

    /**
     * Stops a running measurement (500 ms), reads the serial number (presence check) and starts
     * the standard periodic measurement (a sample every 5 s).
     *
     * @throws IOException on a bus error or a CRC mismatch
     */
    public synchronized void init() throws IOException {
        mode = MODE_IDLE
        command(CMD_STOP_PERIODIC)
        delayMs(STOP_MS)
        readWords(CMD_SERIAL_NUMBER, 3, CMD_MS)
        startMode(MODE_PERIODIC)
    }

    /**
     * Waits for the next sample (data-ready polled every 100 ms for up to 6 s, 35 s in low-power
     * periodic mode), reads the 9-byte measurement and verifies all three CRCs.
     *
     * @return CO₂ (ppm), temperature (°C) and humidity (%RH)
     * @throws Scd41Exception on a timeout or a CRC mismatch
     * @throws IOException    on a bus error
     */
    public synchronized Measurement read() throws IOException {
        long timeout = mode == MODE_LOW_POWER ? TIMEOUT_LOW_POWER_MS : TIMEOUT_MS
        long start = nowMs()
        while (!dataReadyStatus()) {
            if (nowMs() - start >= timeout) throw new Scd41Exception("SCD41 no new measurement within " + timeout + " ms")
            delayMs(POLL_MS)
        }
        return readMeasurementWords()
    }
}
