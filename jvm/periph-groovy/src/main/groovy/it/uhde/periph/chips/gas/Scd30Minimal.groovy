package it.uhde.periph.chips.gas

import groovy.transform.CompileStatic

import it.uhde.periph.connection.Connection

import java.io.IOException

/**
 * SCD30 NDIR CO₂, temperature and humidity sensor module (Sensirion) — minimal interface:
 * {@link #init()} starts the continuous measurement, {@link #read()} returns the next sample.
 *
 * <p>The SCD30 speaks a command protocol on I²C (fixed address {@code 0x61}): a 16-bit command is
 * written MSB first, optionally followed by a 16-bit argument and its CRC-8; a response is read in
 * a separate transaction at least 3 ms later as 16-bit words, each followed by a CRC-8 (polynomial
 * {@code 0x31}, init {@code 0xFF}). There is no register file, so the driver uses a plain
 * {@link Connection}. The module stretches SCL for up to about 150 ms; the I²C master must support
 * clock stretching (otherwise lower the bus to 50 kHz).
 *
 * <p>Module defaults: interval 2 s, ASC off, no altitude or pressure compensation, temperature
 * offset 0. Settings stored in the module are never rewritten by {@link #init()}. The constructor
 * does no bus access.
 */
@CompileStatic
public class Scd30Minimal {

    /** SCD30 data error: CRC mismatch, short read or no new measurement within the timeout. */
    public static class Scd30Exception extends IOException {
        /** @param message description */
        public Scd30Exception(String message) { super(message) }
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
    public static final int ADDRESS = 0x61

    protected static final int CMD_START = 0x0010
    protected static final int CMD_STOP = 0x0104
    protected static final int CMD_INTERVAL = 0x4600
    protected static final int CMD_DATA_READY = 0x0202
    protected static final int CMD_READ_MEASUREMENT = 0x0300
    protected static final int CMD_ASC = 0x5306
    protected static final int CMD_FRC = 0x5204
    protected static final int CMD_TEMPERATURE_OFFSET = 0x5403
    protected static final int CMD_ALTITUDE = 0x5102
    protected static final int CMD_FIRMWARE = 0xD100
    protected static final int CMD_SOFT_RESET = 0xD304

    protected final Connection connection
    protected int interval = 2
    protected int pressurePa
    protected boolean running
    /** Command → response delay in ms (3). */
    protected long readDelayMs = 3
    /** Data-ready polling period of {@link #read()} in ms (100). */
    protected long pollMs = 100
    /** Timeout margin of {@link #read()} on top of the interval in ms (1000). */
    protected long marginMs = 1000
    /** Wait after a soft reset in ms (2000). */
    protected long resetMs = 2000

    /**
     * Creates the driver; no bus access.
     *
     * @param connection plain I²C connection bound to {@code 0x61}
     */
    public Scd30Minimal(Connection connection) {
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

    protected static void sleep(long ms) throws IOException {
        if (ms <= 0) return
        try {
            Thread.sleep(ms)
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
            throw new IOException("interrupted", e)
        }
    }

    protected final void command(int cmd) throws IOException {
        connection.write([(byte) (cmd >> 8), (byte) cmd] as byte[])
    }

    protected final void commandArg(int cmd, int arg) throws IOException {
        byte[] b = [(byte) (cmd >> 8), (byte) cmd, (byte) (arg >> 8), (byte) arg, (byte) 0] as byte[]
        b[4] = (byte) crc8(b, 2, 2)
        connection.write(b)
    }

    protected final int[] readWords(int cmd, int count) throws IOException {
        command(cmd)
        sleep(readDelayMs)
        byte[] b = connection.read(3 * count)
        if (b == null || b.length != 3 * count) throw new Scd30Exception("SCD30 short read")
        int[] words = new int[count]
        for (int i = 0; i < count; i++) {
            if (crc8(b, 3 * i, 2) != (b[3 * i + 2] & 0xFF)) throw new Scd30Exception("SCD30 CRC mismatch")
            words[i] = ((b[3 * i] & 0xFF) << 8) | (b[3 * i + 1] & 0xFF)
        }
        return words
    }

    protected final int readOne(int cmd) throws IOException {
        return readWords(cmd, 1)[0]
    }

    protected final void startMeasurement(int pressurePa) throws IOException {
        commandArg(CMD_START, pressurePa == 0 ? 0 : (pressurePa + 50).intdiv(100))
        this.pressurePa = pressurePa
        running = true
    }

    protected final boolean dataReadyStatus() throws IOException {
        return readOne(CMD_DATA_READY) == 1
    }

    protected final Measurement readMeasurementWords() throws IOException {
        int[] w = readWords(CMD_READ_MEASUREMENT, 6)
        return new Measurement(Float.intBitsToFloat((w[0] << 16) | w[1]),
                Float.intBitsToFloat((w[2] << 16) | w[3]), Float.intBitsToFloat((w[4] << 16) | w[5]))
    }

    /**
     * Reads the firmware version (presence check) and the stored interval, then starts the
     * continuous measurement without pressure compensation.
     *
     * @throws IOException on a bus error or a CRC mismatch
     */
    public synchronized void init() throws IOException {
        readOne(CMD_FIRMWARE)
        int iv = readOne(CMD_INTERVAL)
        interval = iv >= 2 && iv <= 1800 ? iv : 2
        startMeasurement(0)
    }

    /**
     * Waits for the next sample (data-ready polled every 100 ms for up to the interval plus 1 s),
     * reads the 18-byte measurement and verifies all six CRCs.
     *
     * @return CO₂ (ppm), temperature (°C) and humidity (%RH)
     * @throws Scd30Exception on a timeout or a CRC mismatch
     * @throws IOException    on a bus error
     */
    public synchronized Measurement read() throws IOException {
        long deadline = System.currentTimeMillis() + interval * 1000L + marginMs
        while (!dataReadyStatus()) {
            if (System.currentTimeMillis() >= deadline) throw new Scd30Exception("SCD30 no new measurement")
            sleep(pollMs)
        }
        return readMeasurementWords()
    }
}
