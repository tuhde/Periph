package it.uhde.periph.chips.gas;

import it.uhde.periph.connection.Connection;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * SPS30 — laser particulate matter sensor (Sensirion), minimal driver.
 *
 * <p>The SPS30 speaks a pointer protocol on I²C (fixed address {@code 0x69}, SEL tied to GND before
 * power-up): a 16-bit pointer address is written MSB first ("set pointer"), optionally followed by
 * data words each with a CRC-8 (polynomial 0x31, init 0xFF); a read returns 16-bit words, each
 * followed by a CRC-8. There is no register file, so the driver uses a plain {@link Connection}.
 *
 * <p>{@link #init()} reads the article code (presence check) and starts the measurement (the fan
 * starts; first valid values after &lt; 8 s). {@link #read()} waits for the next sample (one per
 * second) and returns the four mass concentrations. The auto-cleaning interval is left at the
 * stored value (default 7 days, not rewritten).
 */
public class Sps30Minimal {

    /** SPS30 error: CRC mismatch, short read or data-ready timeout. */
    public static class Sps30Exception extends IOException {
        /** @param message description */
        public Sps30Exception(String message) { super(message); }
    }

    /**
     * Mass concentrations in µg/m³.
     *
     * @param pm1_0 PM1.0, µg/m³
     * @param pm2_5 PM2.5, µg/m³
     * @param pm4_0 PM4.0, µg/m³
     * @param pm10  PM10, µg/m³
     */
    public record Mass(double pm1_0, double pm2_5, double pm4_0, double pm10) {}

    /**
     * Cumulative number concentrations in 1/cm³ (particles from 0.3 µm up to the bin size).
     *
     * @param nc0_5 0.3–0.5 µm, 1/cm³
     * @param nc1_0 0.3–1.0 µm, 1/cm³
     * @param nc2_5 0.3–2.5 µm, 1/cm³
     * @param nc4_0 0.3–4.0 µm, 1/cm³
     * @param nc10  0.3–10 µm, 1/cm³
     */
    public record NumberConcentration(double nc0_5, double nc1_0, double nc2_5, double nc4_0, double nc10) {}

    /**
     * All ten measured values.
     *
     * @param mass          mass concentrations, µg/m³
     * @param number        number concentrations, 1/cm³
     * @param typicalSizeUm typical particle size, µm
     */
    public record Measurement(Mass mass, NumberConcentration number, double typicalSizeUm) {}

    /** Fixed 7-bit I²C address. */
    public static final int ADDRESS = 0x69;

    protected static final int PTR_START_MEASUREMENT = 0x0010;
    protected static final int PTR_STOP_MEASUREMENT = 0x0104;
    protected static final int PTR_READ_DATA_READY = 0x0202;
    protected static final int PTR_READ_MEASURED_VALUES = 0x0300;
    protected static final int PTR_AUTO_CLEANING_INTERVAL = 0x8004;
    protected static final int PTR_START_FAN_CLEANING = 0x5607;
    protected static final int PTR_ARTICLE_CODE = 0xD025;
    protected static final int PTR_SERIAL_NUMBER = 0xD033;
    protected static final int PTR_RESET = 0xD304;

    protected static final int MEASUREMENT_MODE = 0x0300;   // data bytes 0x03 (mode), 0x00 (dummy)
    protected static final long COMMAND_MS = 20;
    protected static final long RESET_MS = 100;
    protected static final long FAN_CLEANING_MS = 10_000;
    protected static final long POLL_MS = 100;
    protected static final int POLL_COUNT = 40;              // 1 s sampling interval + 3 s margin
    protected static final int STRING_WORDS = 16;            // 32 characters, 2 per word + CRC

    protected final Connection connection;

    /**
     * Creates the driver; no bus access.
     *
     * @param connection plain I²C connection bound to {@code 0x69}
     */
    public Sps30Minimal(Connection connection) {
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

    /**
     * Sets the pointer, optionally followed by data words with CRCs.
     *
     * @param pointer 16-bit pointer address
     * @param words   data words
     * @throws IOException on a bus error
     */
    protected final void writePointer(int pointer, int... words) throws IOException {
        byte[] b = new byte[2 + 3 * words.length];
        b[0] = (byte) (pointer >> 8);
        b[1] = (byte) pointer;
        for (int i = 0; i < words.length; i++) {
            b[2 + 3 * i] = (byte) (words[i] >> 8);
            b[3 + 3 * i] = (byte) words[i];
            b[4 + 3 * i] = (byte) crc8(b, 2 + 3 * i, 2);
        }
        connection.write(b);
    }

    /**
     * Writes a command (pointer + data words) and waits the 20 ms execution time.
     *
     * @param pointer 16-bit pointer address
     * @param words   data words
     * @throws IOException on a bus error
     */
    protected final void command(int pointer, int... words) throws IOException {
        writePointer(pointer, words);
        sleep(COMMAND_MS);
    }

    /**
     * Sets the pointer and reads {@code count} CRC-checked words.
     *
     * @param pointer 16-bit pointer address
     * @param count   number of words
     * @return the data bytes ({@code 2 × count}, CRCs removed)
     * @throws IOException on a bus error, a CRC mismatch or a short read
     */
    protected final byte[] readBytes(int pointer, int count) throws IOException {
        writePointer(pointer);
        byte[] b = connection.read(3 * count);
        if (b == null || b.length != 3 * count) throw new Sps30Exception("SPS30 short read");
        byte[] out = new byte[2 * count];
        for (int i = 0; i < count; i++) {
            if (crc8(b, 3 * i, 2) != (b[3 * i + 2] & 0xFF)) throw new Sps30Exception("SPS30 CRC mismatch");
            out[2 * i] = b[3 * i];
            out[2 * i + 1] = b[3 * i + 1];
        }
        return out;
    }

    /**
     * Reads a zero-terminated ASCII string (up to 32 characters).
     *
     * @param pointer 16-bit pointer address
     * @return the string
     * @throws IOException on a bus error or a CRC mismatch
     */
    protected final String readString(int pointer) throws IOException {
        byte[] raw = readBytes(pointer, STRING_WORDS);
        int n = 0;
        while (n < raw.length && raw[n] != 0) n++;
        return new String(raw, 0, n, StandardCharsets.US_ASCII);
    }

    /**
     * Reads the data-ready flag.
     *
     * @return true if a new measurement is ready
     * @throws IOException on a bus error or a CRC mismatch
     */
    protected final boolean isReady() throws IOException {
        return readBytes(PTR_READ_DATA_READY, 1)[1] == 0x01;
    }

    /**
     * Polls the data-ready flag every 100 ms (up to 4 s), then reads and converts the ten values.
     *
     * @return all ten values
     * @throws IOException on a bus error, a CRC mismatch, a short read or a timeout
     */
    protected final Measurement readValues() throws IOException {
        boolean ready = false;
        for (int i = 0; i < POLL_COUNT; i++) {
            if (isReady()) {
                ready = true;
                break;
            }
            sleep(POLL_MS);
        }
        if (!ready) throw new Sps30Exception("SPS30 data-ready timeout (is the measurement started?)");
        ByteBuffer f = ByteBuffer.wrap(readBytes(PTR_READ_MEASURED_VALUES, 20));
        double[] v = new double[10];
        for (int i = 0; i < 10; i++) v[i] = f.getFloat();
        return new Measurement(new Mass(v[0], v[1], v[2], v[3]),
                new NumberConcentration(v[4], v[5], v[6], v[7], v[8]), v[9]);
    }

    /**
     * Reads the article code (presence check) and starts the measurement ({@code 0x0010}, 20 ms).
     *
     * @throws IOException on a bus error or a CRC mismatch
     */
    public synchronized void init() throws IOException {
        readString(PTR_ARTICLE_CODE);
        command(PTR_START_MEASUREMENT, MEASUREMENT_MODE);
    }

    /**
     * Waits for the next sample and returns the mass concentrations. Polls the data-ready flag
     * ({@code 0x0202}) every 100 ms for up to 4 s (the 1 s sampling interval plus 3 s), then reads
     * {@code 0x0300} (60 bytes, 20 CRCs).
     *
     * @return PM1.0, PM2.5, PM4.0 and PM10 in µg/m³
     * @throws Sps30Exception on a CRC mismatch, a short read or a data-ready timeout
     * @throws IOException    on a bus error
     */
    public synchronized Mass read() throws IOException {
        return readValues().mass();
    }
}
