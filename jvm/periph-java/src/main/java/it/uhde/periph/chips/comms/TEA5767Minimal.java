package it.uhde.periph.chips.comms;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * TEA5767 — single-chip FM stereo radio with I²C interface (minimal driver).
 *
 * <p>Tunes to a station, mutes, and seeks the next station. No configuration
 * required beyond the connection.
 *
 * <p>The TEA5767 has no registers: every write sends five control bytes in
 * fixed order and every read returns five status bytes. This driver keeps a
 * 5-byte shadow of the control bytes and always writes all of them. Defaults
 * match the common modules: 32.768 kHz crystal, high-side injection, US/Europe
 * search band, 50 µs de-emphasis, soft mute, high cut control and stereo noise
 * cancelling on.
 *
 * <p>Fixed I²C address: 0x60.
 */
public class TEA5767Minimal {

    /** Clock source: 32.768 kHz crystal. */
    public static final int CLOCK_32K = 0;
    /** Clock source: 13 MHz crystal. */
    public static final int CLOCK_13M = 1;
    /** Clock source: 6.5 MHz external clock on XTAL2. */
    public static final int CLOCK_6M5 = 2;

    // Write block bit masks (W1..W5 = index 0..4 of the shadow).
    protected static final int MUTE = 0x80;      // W1
    protected static final int SM = 0x40;        // W1
    protected static final int SUD = 0x80;       // W3
    protected static final int SSL_SHIFT = 5;    // W3 bits 6:5
    protected static final int SSL_MASK = 0x60;
    protected static final int HLSI = 0x10;      // W3
    protected static final int MS = 0x08;        // W3
    protected static final int MR = 0x04;        // W3
    protected static final int ML = 0x02;        // W3
    protected static final int SWP1 = 0x01;      // W3
    protected static final int SWP2 = 0x80;      // W4
    protected static final int STBY = 0x40;      // W4
    protected static final int BL = 0x20;        // W4
    protected static final int XTAL = 0x10;      // W4
    protected static final int SMUTE = 0x08;     // W4
    protected static final int HCC = 0x04;       // W4
    protected static final int SNC = 0x02;       // W4
    protected static final int SI = 0x01;        // W4
    protected static final int PLLREF = 0x80;    // W5
    protected static final int DTC = 0x40;       // W5

    // Read block bit masks.
    protected static final int RF = 0x80;        // R1
    protected static final int BLF = 0x40;       // R1
    protected static final int STEREO = 0x80;    // R3

    private static final long F_IF_HZ = 225_000L;
    private static final double FREQ_MIN_MHZ = 76.0;
    private static final double FREQ_MAX_MHZ = 108.0;

    // Datasheet Fig 3: PLL and level ADC are valid 10 ms after a write.
    private static final int SETTLE_MS = 10;
    // RF poll after a preset tune: 18 x 5 ms (+ the 10 ms settle = 100 ms).
    private static final int TUNE_POLL_MS = 5;
    private static final int TUNE_POLLS = 18;
    // Search: poll every 10 ms, give up after 10 s.
    private static final int SEEK_POLL_MS = 10;
    private static final int SEEK_POLLS = 1000;

    protected final Connection connection;
    protected final int[] w = new int[5];
    protected int clock = CLOCK_32K;
    protected boolean highSide = true;
    protected boolean muted = false;
    protected double freq;

    /**
     * Construct the driver, write all five control bytes and wait for the
     * initial tuning to settle.
     *
     * @param connection    I²C connection bound to address 0x60 (plain read/write)
     * @param frequencyMhz  initial frequency in MHz, 76.0-108.0
     * @throws IOException on I²C error
     * @throws IllegalArgumentException if the frequency is out of range
     */
    public TEA5767Minimal(Connection connection, double frequencyMhz) throws IOException {
        checkFrequency(frequencyMhz);
        this.connection = connection;
        this.freq = frequencyMhz;
        int pll = freqToPll(frequencyMhz, true, CLOCK_32K);
        w[0] = (pll >> 8) & 0x3F;
        w[1] = pll & 0xFF;
        w[2] = (2 << SSL_SHIFT) | HLSI;
        w[3] = XTAL | SMUTE | HCC | SNC;
        w[4] = 0x00;
        write();
        waitTuned();
    }

    /**
     * Construct the driver at the default frequency of 100.0 MHz.
     *
     * @param connection I²C connection bound to address 0x60
     * @throws IOException on I²C error
     */
    public TEA5767Minimal(Connection connection) throws IOException {
        this(connection, 100.0);
    }

    private static void checkFrequency(double frequencyMhz) {
        if (!(frequencyMhz >= FREQ_MIN_MHZ && frequencyMhz <= FREQ_MAX_MHZ)) {
            throw new IllegalArgumentException("frequencyMhz must be 76.0-108.0");
        }
    }

    private static long frefHz(int clock) {
        return clock == CLOCK_32K ? 32_768L : 50_000L;
    }

    /**
     * Convert a frequency to the 14-bit PLL word (datasheet formula, round half up).
     *
     * @param frequencyMhz frequency in MHz
     * @param highSide     true for high-side injection
     * @param clock        CLOCK_32K, CLOCK_13M or CLOCK_6M5
     * @return PLL word, 0-16383
     */
    protected static int freqToPll(double frequencyMhz, boolean highSide, int clock) {
        // Quantize the input to 1 kHz first so float noise cannot move a rounding edge.
        long fHz = (long) Math.floor(frequencyMhz * 1000 + 0.5) * 1000;
        long fLo = highSide ? fHz + F_IF_HZ : fHz - F_IF_HZ;
        long fref = frefHz(clock);
        long n = Math.floorDiv(8 * fLo + fref, 2 * fref);
        return (int) Math.max(0, Math.min(0x3FFF, n));
    }

    /**
     * Convert a PLL word back to a frequency rounded to the nearest 0.05 MHz.
     *
     * @param pll      PLL word
     * @param highSide true for high-side injection
     * @param clock    CLOCK_32K, CLOCK_13M or CLOCK_6M5
     * @return frequency in MHz
     */
    protected static double pllToFreq(int pll, boolean highSide, int clock) {
        long loX4 = pll * frefHz(clock);
        long fX4 = highSide ? loX4 - 4 * F_IF_HZ : loX4 + 4 * F_IF_HZ;
        long steps = Math.floorDiv(fX4 + 100_000, 200_000);
        return steps / 20.0;
    }

    protected static int pllOf(byte[] r) {
        return ((r[0] & 0x3F) << 8) | (r[1] & 0xFF);
    }

    protected static void sleepMs(int ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    protected void write() throws IOException {
        byte[] buf = new byte[5];
        for (int i = 0; i < 5; i++) buf[i] = (byte) w[i];
        connection.write(buf);
        sleepMs(SETTLE_MS);
    }

    protected byte[] read() throws IOException {
        return connection.read(5);
    }

    protected void setPll(int pll) {
        w[0] = (w[0] & 0xC0) | ((pll >> 8) & 0x3F);
        w[1] = pll & 0xFF;
    }

    protected void setBit(int index, int mask, boolean enable) {
        if (enable) w[index] |= mask;
        else w[index] &= ~mask & 0xFF;
    }

    protected void waitTuned() throws IOException {
        if ((w[3] & STBY) != 0) return;
        for (int i = 0; i < TUNE_POLLS; i++) {
            if ((read()[0] & RF) != 0) return;
            sleepMs(TUNE_POLL_MS);
        }
    }

    protected void tune(double frequencyMhz) throws IOException {
        setPll(freqToPll(frequencyMhz, highSide, clock));
        freq = frequencyMhz;
        write();
        waitTuned();
    }

    /**
     * Preset-tune to a frequency, blocking until the tuning has settled.
     *
     * @param frequencyMhz target frequency in MHz, 76.0-108.0
     * @throws IOException on I²C error
     * @throws IllegalArgumentException if the frequency is out of range (nothing written)
     */
    public void setFrequency(double frequencyMhz) throws IOException {
        checkFrequency(frequencyMhz);
        tune(frequencyMhz);
    }

    /**
     * Read the currently tuned frequency from the chip.
     *
     * @return frequency in MHz from the PLL word in R1/R2, rounded to 0.05 MHz
     * @throws IOException on I²C error
     */
    public double frequency() throws IOException {
        return pllToFreq(pllOf(read()), highSide, clock);
    }

    /**
     * Mute or unmute the audio output.
     *
     * @param enable true to mute both channels, false to unmute
     * @throws IOException on I²C error
     */
    public void mute(boolean enable) throws IOException {
        muted = enable;
        setBit(0, MUTE, enable);
        write();
    }

    /**
     * Search for the next station, blocking until the search ends. The audio
     * is muted during the search. At the band limit the tuner is re-tuned to
     * the frequency it had before the seek.
     *
     * @param up true to search upward in frequency, false downward
     * @return found frequency in MHz, or {@code null} at the band limit
     * @throws IOException on I²C error, or if the search does not finish within 10 s
     */
    public Double seek(boolean up) throws IOException {
        double f0 = freq;
        double start = up ? f0 + 0.1 : f0 - 0.1;
        setPll(freqToPll(start, highSide, clock));
        w[0] |= SM | MUTE;
        setBit(2, SUD, up);
        write();
        byte[] r = null;
        for (int i = 0; i < SEEK_POLLS; i++) {
            byte[] s = read();
            if ((s[0] & RF) != 0) {
                r = s;
                break;
            }
            sleepMs(SEEK_POLL_MS);
        }
        w[0] &= ~SM & 0xFF;
        setBit(0, MUTE, muted);
        if (r == null) {
            tune(f0);
            throw new IOException("TEA5767 seek timeout");
        }
        int pll = pllOf(r);
        setPll(pll);
        write();
        if ((r[0] & BLF) != 0) {
            tune(f0);
            return null;
        }
        waitTuned();
        freq = pllToFreq(pll, highSide, clock);
        return freq;
    }
}
