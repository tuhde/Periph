package it.uhde.periph.chips.light

import groovy.transform.CompileStatic

import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * TSL2591 very-high-sensitivity ambient light sensor (ams OSRAM) — minimal interface.
 *
 * <p>Channel 0 responds to visible and infrared light, channel 1 to infrared; the two
 * 16-bit integrating ADC counts are combined with the ams DN40 formula into lux (dynamic
 * range about 600 000 000 : 1). The I²C address is fixed at 0x29. Every register access
 * starts with the command byte {@code 0xA0 | register}; both channels are read in one
 * 4-byte block read ({@code 0xB4}) so the pair belongs to one integration.
 *
 * <p>The constructor checks ID = 0x50, selects medium gain (≈ 25×) and 100 ms, enables
 * the ALS and waits for STATUS.AVALID.
 */
@CompileStatic
class Tsl2591Minimal {

    /** 7-bit I²C address (fixed). */
    public static final int DEFAULT_ADDRESS = 0x29

    /** Value of the ID register. */
    public static final int DEVICE_ID = 0x50

    /** Low gain (1×), CONFIG.AGAIN = 00. */
    public static final int GAIN_LOW = 0x00
    /** Medium gain (≈ 25×), CONFIG.AGAIN = 01. */
    public static final int GAIN_MEDIUM = 0x10
    /** High gain (≈ 428×), CONFIG.AGAIN = 10. */
    public static final int GAIN_HIGH = 0x20
    /** Maximum gain (≈ 9876×), CONFIG.AGAIN = 11. */
    public static final int GAIN_MAX = 0x30

    /** 100 ms integration (full scale 36863). */
    public static final int ATIME_100MS = 0
    /** 200 ms integration. */
    public static final int ATIME_200MS = 1
    /** 300 ms integration. */
    public static final int ATIME_300MS = 2
    /** 400 ms integration. */
    public static final int ATIME_400MS = 3
    /** 500 ms integration. */
    public static final int ATIME_500MS = 4
    /** 600 ms integration. */
    public static final int ATIME_600MS = 5

    /** Scale for every wait in percent (default 100; unit tests set 0 to skip the sleeps). */
    public static volatile int waitPercent = 100

    /** Thrown when a channel count is at or above the full-scale count of the integration time. */
    public static class SaturatedException extends IOException {
        /** Channel 0 count. */
        public final int ch0
        /** Channel 1 count. */
        public final int ch1

        /**
         * @param ch0 channel 0 count
         * @param ch1 channel 1 count
         */
        public SaturatedException(int ch0, int ch1) {
            super("TSL2591: channel saturated (ch0=" + ch0 + ", ch1=" + ch1 + ")")
            this.ch0 = ch0
            this.ch1 = ch1
        }
    }

    protected static final int CMD = 0xA0
    protected static final int REG_ENABLE = 0x00
    protected static final int REG_CONFIG = 0x01
    protected static final int REG_ID = 0x12
    protected static final int REG_STATUS = 0x13
    protected static final int REG_C0DATAL = 0x14
    protected static final int ENABLE_PON = 0x01
    protected static final int ENABLE_AEN = 0x02
    protected static final int STATUS_AVALID = 0x01
    protected static final int POLL_MS = 5

    /** Nominal gain factors of the ams formula, indexed by AGAIN (gain &gt;&gt; 4). */
    private static final double[] GAIN_FACTOR = [1.0, 25.0, 428.0, 9876.0]
    /** Glass attenuation × device factor of the ams DN40 formula. */
    private static final double LUX_DF = 408.0

    protected final RegisterConnection connection
    protected int curGain = GAIN_MEDIUM
    protected int curATime = ATIME_100MS
    protected int enableBits = ENABLE_PON | ENABLE_AEN

    /**
     * Construct the driver and run the initialization sequence: check ID = 0x50,
     * CONFIG ← 0x10 (medium gain, 100 ms), ENABLE ← 0x03 (PON | AEN), wait for STATUS.AVALID.
     *
     * @param connection I²C register connection bound to the device (0x29)
     * @throws IOException on bus error, an unexpected ID or an AVALID timeout
     */
    public Tsl2591Minimal(RegisterConnection connection) throws IOException {
        this.connection = connection
        if (readByte(REG_ID) != DEVICE_ID) {
            throw new IOException("TSL2591: unexpected device ID")
        }
        applyDefaults()
    }

    /**
     * Full-scale ADC count of an integration time.
     *
     * @param atime {@link #ATIME_100MS} … {@link #ATIME_600MS}
     * @return 36863 for 100 ms, 65535 for 200 ms and longer
     */
    public static int saturationCount(int atime) {
        return atime == ATIME_100MS ? 36863 : 65535
    }

    /**
     * Convert raw counts into lux with the ams DN40 formula: {@code cpl = atime_ms × again / 408},
     * {@code lux = (ch0 − ch1)(1 − ch1/ch0) / cpl} with the nominal gain factors 1 / 25 / 428 / 9876.
     *
     * @param ch0   channel 0 count (visible + IR)
     * @param ch1   channel 1 count (IR)
     * @param gain  {@link #GAIN_LOW} … {@link #GAIN_MAX}
     * @param atime {@link #ATIME_100MS} … {@link #ATIME_600MS}
     * @return lux; 0 for ch0 = 0
     * @throws IllegalArgumentException for an invalid gain or atime
     */
    public static double calculateLux(int ch0, int ch1, int gain, int atime) {
        if (!validGain(gain)) throw new IllegalArgumentException("gain must be GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH or GAIN_MAX")
        if (atime < 0 || atime > ATIME_600MS) throw new IllegalArgumentException("atime must be 0-5")
        if (ch0 <= 0) return 0.0d
        double c0 = ch0
        double c1 = ch1
        double cpl = ((atime + 1) * 100.0d * GAIN_FACTOR[gain >> 4]) / LUX_DF
        return ((c0 - c1) * (1.0d - c1 / c0)) / cpl
    }

    protected static boolean validGain(int gain) {
        return gain == GAIN_LOW || gain == GAIN_MEDIUM || gain == GAIN_HIGH || gain == GAIN_MAX
    }

    protected static void sleepMs(int ms) {
        long scaled = ((long) ms * waitPercent).intdiv(100) as long
        if (scaled <= 0) return
        try {
            Thread.sleep(scaled)
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
        }
    }

    protected int readByte(int reg) throws IOException {
        return connection.read(CMD | reg, 1)[0] & 0xFF
    }

    protected void writeByte(int reg, int value) throws IOException {
        connection.write(CMD | reg, [(byte) value] as byte[])
    }

    protected void applyDefaults() throws IOException {
        curGain = GAIN_MEDIUM
        curATime = ATIME_100MS
        enableBits = ENABLE_PON | ENABLE_AEN
        writeByte(REG_CONFIG, curGain | curATime)
        writeByte(REG_ENABLE, enableBits)
        waitValid()
    }

    protected void waitValid() throws IOException {
        int timeoutMs = (curATime + 1) * 110 + 10
        for (int i = 0; i < timeoutMs.intdiv(POLL_MS) + 1; i++) {
            if ((readByte(REG_STATUS) & STATUS_AVALID) != 0) return
            sleepMs(POLL_MS)
        }
        throw new IOException("TSL2591: timeout waiting for AVALID")
    }

    protected int[] readChannels() throws IOException {
        waitValid()
        byte[] b = connection.read(CMD | REG_C0DATAL, 4)
        return [(b[0] & 0xFF) | ((b[1] & 0xFF) << 8), (b[2] & 0xFF) | ((b[3] & 0xFF) << 8)] as int[]
    }

    protected double luxFrom(int ch0, int ch1) throws SaturatedException {
        int limit = saturationCount(curATime)
        if (ch0 >= limit || ch1 >= limit) throw new SaturatedException(ch0, ch1)
        return calculateLux(ch0, ch1, curGain, curATime)
    }

    /**
     * Read the illuminance: waits for AVALID, block-reads both channels and applies the ams formula.
     *
     * @return lux; 0 when channel 0 reads 0
     * @throws SaturatedException if a channel is at or above 36863 (100 ms) / 65535 (200 ms and longer)
     * @throws IOException on bus error or an AVALID timeout
     */
    public double read() throws IOException {
        int[] ch = readChannels()
        return luxFrom(ch[0], ch[1])
    }
}
