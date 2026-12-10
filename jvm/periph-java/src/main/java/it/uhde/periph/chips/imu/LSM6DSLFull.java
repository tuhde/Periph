package it.uhde.periph.chips.imu;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;
import java.util.function.IntConsumer;

/**
 * LSM6DSL — 6-axis inertial measurement unit (STMicroelectronics), full driver extending
 * {@link LSM6DSLMinimal}.
 *
 * <p>Adds raw and burst reads, temperature, timestamp, full-scale / ODR / filter configuration,
 * accelerometer offsets, the FIFO, the embedded functions (wake-up, free fall, tap, orientation,
 * inactivity, pedometer, tilt, significant motion), self-test and interrupts.
 */
public class LSM6DSLFull extends LSM6DSLMinimal {

    /** Interrupt source: accelerometer data ready. */
    public static final int SOURCE_DATA_READY_XL = 0x0001;
    /** Interrupt source: gyroscope data ready. */
    public static final int SOURCE_DATA_READY_G = 0x0002;
    /** Interrupt source: temperature data ready (INT2 only). */
    public static final int SOURCE_DATA_READY_TEMP = 0x0004;
    /** Interrupt source: FIFO threshold. */
    public static final int SOURCE_FIFO_THRESHOLD = 0x0008;
    /** Interrupt source: FIFO overrun. */
    public static final int SOURCE_FIFO_OVERRUN = 0x0010;
    /** Interrupt source: FIFO full. */
    public static final int SOURCE_FIFO_FULL = 0x0020;
    /** Interrupt source: wake-up. */
    public static final int SOURCE_WAKE_UP = 0x0040;
    /** Interrupt source: free fall. */
    public static final int SOURCE_FREE_FALL = 0x0080;
    /** Interrupt source: inactivity (sleep). */
    public static final int SOURCE_SLEEP = 0x0100;
    /** Interrupt source: single tap. */
    public static final int SOURCE_SINGLE_TAP = 0x0200;
    /** Interrupt source: double tap. */
    public static final int SOURCE_DOUBLE_TAP = 0x0400;
    /** Interrupt source: 4D/6D orientation change. */
    public static final int SOURCE_ORIENTATION = 0x0800;
    /** Interrupt source: tilt. */
    public static final int SOURCE_TILT = 0x1000;
    /** Interrupt source: step detected (INT1 only). */
    public static final int SOURCE_STEP_DETECTED = 0x2000;
    /** Interrupt source: significant motion (INT1 only). */
    public static final int SOURCE_SIGNIFICANT_MOTION = 0x4000;
    /** Interrupt source: step counter overflow (INT2 only). */
    public static final int SOURCE_STEP_OVERFLOW = 0x8000;

    private static final int FUNC_PEDO = 1;
    private static final int FUNC_TILT = 2;
    private static final int FUNC_SIGM = 4;
    private static final int FUNC_FILT = 8;

    private static final int[] FS_XL_CODE = {0, 2, 3, 1};
    private static final int[] FF_TABLE = {156, 219, 250, 312, 344, 406, 469, 500};

    /** One coherent sample from {@link #readAll()}. */
    public static final class Sample {
        /** Acceleration {x, y, z} in m/s². */
        public final double[] accel;
        /** Angular rate {x, y, z} in rad/s. */
        public final double[] gyro;
        /** Die temperature in °C. */
        public final double tempC;

        Sample(double[] accel, double[] gyro, double tempC) {
            this.accel = accel;
            this.gyro = gyro;
            this.tempC = tempC;
        }
    }

    /** Tap event from {@link #tapStatus()}. */
    public static final class TapStatus {
        /** 0 none, 1 single tap, 2 double tap. */
        public final int count;
        /** Axis mask: bit 0 X, bit 1 Y, bit 2 Z. */
        public final int axes;
        /** True for the negative direction of the tap. */
        public final boolean negative;

        TapStatus(int count, int axes, boolean negative) {
            this.count = count;
            this.axes = axes;
            this.negative = negative;
        }
    }

    /** Result of a self-test. */
    public static final class SelfTestResult {
        /** True when every axis changed within the datasheet limits. */
        public final boolean passed;
        /** Output change {x, y, z}: m/s² (accelerometer) or rad/s (gyroscope). */
        public final double[] values;

        SelfTestResult(boolean passed, double[] values) {
            this.passed = passed;
            this.values = values;
        }
    }

    private int tapCfg, tapThs, wakeThs, wakeDur;
    private int int1, int2, md1, md2;
    private int fifoModeOdr;
    private int funcUsers;
    private IntConsumer callback;
    private InputPin intPin;
    private Thread pollThread;
    private volatile boolean polling;
    private final EdgeHandler edgeHandler = this::handleEdge;

    /**
     * Reset the device and write the default configuration.
     *
     * @param connection register connection bound to the device
     * @throws IOException on bus error or a wrong {@code WHO_AM_I}
     */
    public LSM6DSLFull(RegisterConnection connection) throws IOException {
        super(connection);
    }

    // -- low-level helpers -------------------------------------------------

    private void writeCtrl1(int v) throws IOException { ctrl1 = v & 0xFF; w(REG_CTRL1_XL, ctrl1); }
    private void writeCtrl2(int v) throws IOException { ctrl2 = v & 0xFF; w(REG_CTRL2_G, ctrl2); }
    private void writeCtrl3(int v) throws IOException { ctrl3 = (v | 0x44) & 0xFF; w(REG_CTRL3_C, ctrl3); }
    private void writeCtrl4(int v) throws IOException { ctrl4 = v & 0xFF; w(REG_CTRL4_C, ctrl4); }
    private void writeCtrl6(int v) throws IOException { ctrl6 = v & 0xFF; w(REG_CTRL6_C, ctrl6); }
    private void writeCtrl7(int v) throws IOException { ctrl7 = v & 0xFF; w(REG_CTRL7_G, ctrl7); }
    private void writeCtrl8(int v) throws IOException { ctrl8 = v & 0xFF; w(REG_CTRL8_XL, ctrl8); }
    private void writeCtrl10(int v) throws IOException { ctrl10 = v & 0xFF; w(REG_CTRL10_C, ctrl10); }
    private void writeTapCfg(int v) throws IOException { tapCfg = v & 0xFF; w(REG_TAP_CFG, tapCfg); }

    private static int bit(boolean cond, int mask) {
        return cond ? mask : 0;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private void basicInts() throws IOException {
        if ((tapCfg & 0x80) == 0) writeTapCfg(tapCfg | 0x80);
    }

    /** Track the users of CTRL10_C.FUNC_EN and update the bit. */
    private void funcEn(int user, boolean on) throws IOException {
        if (on) funcUsers |= user; else funcUsers &= ~user;
        writeCtrl10(funcUsers != 0 ? (ctrl10 | 0x04) : (ctrl10 & ~0x04));
    }

    /** Write bank-A registers with both sensors powered down. */
    private void bankAWrite(int... regValuePairs) throws IOException {
        int c1 = ctrl1;
        int c2 = ctrl2;
        w(REG_CTRL1_XL, c1 & 0x0F);
        w(REG_CTRL2_G, c2 & 0x0F);
        w(REG_FUNC_CFG_ACCESS, 0x80);
        for (int i = 0; i < regValuePairs.length; i += 2) w(regValuePairs[i], regValuePairs[i + 1]);
        w(REG_FUNC_CFG_ACCESS, 0x00);
        w(REG_CTRL1_XL, c1);
        w(REG_CTRL2_G, c2);
        sleepMs(80);
    }

    private double fullScaleG() {
        return 2 << accelFs;
    }

    // -- raw data and conversions -----------------------------------------

    /**
     * Read raw acceleration counts.
     *
     * @return signed 16-bit {x, y, z}
     * @throws IOException on bus error
     */
    public int[] accelRaw() throws IOException {
        byte[] b = connection.read(REG_OUTX_L_XL, 6);
        return new int[]{le16(b, 0), le16(b, 2), le16(b, 4)};
    }

    /**
     * Read raw angular-rate counts.
     *
     * @return signed 16-bit {x, y, z}
     * @throws IOException on bus error
     */
    public int[] gyroRaw() throws IOException {
        byte[] b = connection.read(REG_OUTX_L_G, 6);
        return new int[]{le16(b, 0), le16(b, 2), le16(b, 4)};
    }

    /**
     * Burst-read temperature, angular rate and acceleration so all three belong to one sample.
     *
     * @return the sample (m/s², rad/s, °C)
     * @throws IOException on bus error
     */
    public Sample readAll() throws IOException {
        byte[] b = connection.read(REG_OUT_TEMP_L, 14);
        double kg = gyroSens() / 1000.0 * DEG_TO_RAD;
        double ka = accelSens() / 1000.0 * G;
        double[] g = new double[3];
        double[] a = new double[3];
        for (int i = 0; i < 3; i++) {
            g[i] = le16(b, 2 + 2 * i) * kg;
            a[i] = le16(b, 8 + 2 * i) * ka;
        }
        return new Sample(a, g, 25.0 + le16(b, 0) / 256.0);
    }

    /**
     * Read the die temperature.
     *
     * @return temperature in °C
     * @throws IOException on bus error
     */
    public double temperature() throws IOException {
        return 25.0 + le16(connection.read(REG_OUT_TEMP_L, 2), 0) / 256.0;
    }

    /**
     * Read the new-data flags ({@code STATUS_REG}).
     *
     * @return {accelerometer, gyroscope, temperature} new-data flags
     * @throws IOException on bus error
     */
    public boolean[] dataReady() throws IOException {
        int v = r1(REG_STATUS);
        return new boolean[]{(v & 0x01) != 0, (v & 0x02) != 0, (v & 0x04) != 0};
    }

    // -- configuration -----------------------------------------------------

    /**
     * Configure the accelerometer (CTRL1_XL, CTRL6_C.XL_HM_MODE).
     *
     * @param fullScale 0 = ±2 g, 1 = ±4 g, 2 = ±8 g, 3 = ±16 g
     * @param odr output data rate code 0–11 (0 power-down, 1 = 12.5 Hz … 10 = 6.66 kHz, 11 = 1.6 Hz low power)
     * @param lowPower disable high-performance mode
     * @throws IOException on bus error
     * @throws IllegalArgumentException on an out-of-range argument
     */
    public void configureAccel(int fullScale, int odr, boolean lowPower) throws IOException {
        if (fullScale < 0 || fullScale > 3 || odr < 0 || odr > 11) {
            throw new IllegalArgumentException("invalid accelerometer configuration");
        }
        accelFs = fullScale;
        writeCtrl6((ctrl6 & ~0x10) | bit(lowPower || odr == 11, 0x10));
        writeCtrl1((odr << 4) | (FS_XL_CODE[fullScale] << 2) | (ctrl1 & 0x03));
    }

    /**
     * Configure the gyroscope (CTRL2_G, CTRL7_G.G_HM_MODE).
     *
     * @param fullScale 0 = ±125, 1 = ±250, 2 = ±500, 3 = ±1000, 4 = ±2000 dps
     * @param odr output data rate code 0–10 (0 power-down, 1 = 12.5 Hz … 10 = 6.66 kHz)
     * @param lowPower disable high-performance mode
     * @throws IOException on bus error
     * @throws IllegalArgumentException on an out-of-range argument
     */
    public void configureGyro(int fullScale, int odr, boolean lowPower) throws IOException {
        if (fullScale < 0 || fullScale > 4 || odr < 0 || odr > 10) {
            throw new IllegalArgumentException("invalid gyroscope configuration");
        }
        gyroFs = fullScale;
        writeCtrl7((ctrl7 & ~0x80) | bit(lowPower, 0x80));
        int fs = fullScale == 0 ? 0x02 : (fullScale - 1) << 2;
        writeCtrl2((odr << 4) | fs);
    }

    /**
     * Configure the accelerometer filter chain (CTRL1_XL, CTRL8_XL).
     *
     * @param lpf1OdrDiv4 LPF1 bandwidth ODR/4 instead of ODR/2
     * @param analogBw400Hz 400 Hz analog bandwidth instead of 1.5 kHz
     * @param lpf2 enable LPF2
     * @param cutoff HPCF_XL cutoff code 0–3
     * @param highPass route the slope / high-pass filter
     * @param lowNoise low-noise composite filter input
     * @throws IOException on bus error
     * @throws IllegalArgumentException if cutoff is outside 0–3
     */
    public void configureAccelFilters(boolean lpf1OdrDiv4, boolean analogBw400Hz, boolean lpf2, int cutoff,
            boolean highPass, boolean lowNoise) throws IOException {
        if (cutoff < 0 || cutoff > 3) throw new IllegalArgumentException("cutoff must be 0-3");
        writeCtrl1((ctrl1 & ~0x03) | bit(lpf1OdrDiv4, 0x02) | bit(analogBw400Hz, 0x01));
        writeCtrl8((ctrl8 & 0x11) | bit(lpf2, 0x80) | (cutoff << 5) | bit(lowNoise, 0x08) | bit(highPass, 0x04));
        funcEn(FUNC_FILT, lpf2 || highPass);
    }

    /**
     * Configure the gyroscope filters (CTRL4_C, CTRL6_C, CTRL7_G).
     *
     * @param lpf1 enable LPF1
     * @param bandwidth FTYPE bandwidth code 0–3
     * @param highPass enable the high-pass filter
     * @param hpCutoff HPM_G cutoff code 0–3 (16 mHz / 65 mHz / 260 mHz / 1.04 Hz)
     * @throws IOException on bus error
     * @throws IllegalArgumentException on an out-of-range argument
     */
    public void configureGyroFilters(boolean lpf1, int bandwidth, boolean highPass, int hpCutoff)
            throws IOException {
        if (bandwidth < 0 || bandwidth > 3 || hpCutoff < 0 || hpCutoff > 3) {
            throw new IllegalArgumentException("bandwidth and hpCutoff must be 0-3");
        }
        writeCtrl4((ctrl4 & ~0x02) | bit(lpf1, 0x02));
        writeCtrl6((ctrl6 & ~0x03) | bandwidth);
        writeCtrl7((ctrl7 & ~0x70) | bit(highPass, 0x40) | (hpCutoff << 4));
    }

    /**
     * Enable or disable gyroscope sleep mode (CTRL4_C.SLEEP).
     *
     * @param enabled true to put the gyroscope to sleep
     * @throws IOException on bus error
     */
    public void setGyroSleep(boolean enabled) throws IOException {
        writeCtrl4((ctrl4 & ~0x40) | bit(enabled, 0x40));
    }

    // -- timestamp ---------------------------------------------------------

    /**
     * Read the 24-bit timestamp counter (needs {@link #enableTimestamp}).
     *
     * @return counter value
     * @throws IOException on bus error
     */
    public int timestamp() throws IOException {
        byte[] b = connection.read(REG_TIMESTAMP0, 3);
        return (b[0] & 0xFF) | ((b[1] & 0xFF) << 8) | ((b[2] & 0xFF) << 16);
    }

    /**
     * Enable the timestamp counter (CTRL10_C.TIMER_EN, WAKE_UP_DUR.TIMER_HR).
     *
     * @param enabled true to run the counter
     * @param highResolution 25 µs per LSB instead of 6.4 ms
     * @throws IOException on bus error
     */
    public void enableTimestamp(boolean enabled, boolean highResolution) throws IOException {
        wakeDur = (wakeDur & ~0x10) | bit(highResolution, 0x10);
        w(REG_WAKE_UP_DUR, wakeDur);
        writeCtrl10((ctrl10 & ~0x20) | bit(enabled, 0x20));
    }

    /**
     * Reset the timestamp counter (writes 0xAA to TIMESTAMP2_REG).
     *
     * @throws IOException on bus error
     */
    public void resetTimestamp() throws IOException {
        w(REG_TIMESTAMP2, 0xAA);
    }

    // -- offsets -----------------------------------------------------------

    /**
     * Set the accelerometer user offsets (volatile). The fine weight (2⁻¹⁰ g, ±0.124 g) is used
     * when every value fits, otherwise the coarse weight (2⁻⁶ g, ±1.98 g). The Z value is negated
     * because the chip subtracts it.
     *
     * @param x X offset in m/s²
     * @param y Y offset in m/s²
     * @param z Z offset in m/s²
     * @throws IOException on bus error
     */
    public void setAccelOffset(double x, double y, double z) throws IOException {
        double[] vals = {x, y, z};
        int[] codes = new int[3];
        int maxAbs = 0;
        for (int i = 0; i < 3; i++) {
            codes[i] = (int) Math.round(vals[i] / G * 1024);
            maxAbs = Math.max(maxAbs, Math.abs(codes[i]));
        }
        boolean coarse = maxAbs > 127;
        if (coarse) {
            for (int i = 0; i < 3; i++) codes[i] = (int) Math.round(vals[i] / G * 64);
        }
        for (int i = 0; i < 3; i++) codes[i] = clamp(codes[i], -127, 127);
        codes[2] = -codes[2];
        writeCtrl6((ctrl6 & ~0x08) | bit(coarse, 0x08));
        for (int i = 0; i < 3; i++) w(REG_X_OFS_USR + i, codes[i] & 0xFF);
    }

    // -- FIFO --------------------------------------------------------------

    /**
     * Configure the FIFO (FIFO_CTRL1 … FIFO_CTRL5); the FIFO is put in bypass first, which empties it.
     *
     * @param mode 0 bypass, 1 FIFO, 3 continuous-to-FIFO, 4 bypass-to-continuous, 6 continuous
     * @param odr FIFO ODR code 0–10
     * @param gyroDecimation 0 = not stored, 1 = none, 2–7 = ÷2 ÷3 ÷4 ÷8 ÷16 ÷32
     * @param accelDecimation 0 = not stored, 1 = none, 2–7 = ÷2 ÷3 ÷4 ÷8 ÷16 ÷32
     * @param watermark threshold in 16-bit words (0–2047, 0 = off)
     * @param stopOnThreshold limit the depth to the threshold
     * @param temperature store temperature as the 4th data set
     * @throws IOException on bus error
     * @throws IllegalArgumentException on an out-of-range argument
     */
    public void configureFifo(int mode, int odr, int gyroDecimation, int accelDecimation, int watermark,
            boolean stopOnThreshold, boolean temperature) throws IOException {
        if (!(mode == 0 || mode == 1 || mode == 3 || mode == 4 || mode == 6) || odr < 0 || odr > 10
                || gyroDecimation < 0 || gyroDecimation > 7 || accelDecimation < 0 || accelDecimation > 7
                || watermark < 0 || watermark > 2047) {
            throw new IllegalArgumentException("invalid FIFO configuration");
        }
        w(REG_FIFO_CTRL5, 0x00);
        w(REG_FIFO_CTRL1, watermark & 0xFF);
        w(REG_FIFO_CTRL2, ((watermark >> 8) & 0x07) | bit(temperature, 0x08));
        w(REG_FIFO_CTRL3, (gyroDecimation << 3) | accelDecimation);
        w(REG_FIFO_CTRL4, bit(stopOnThreshold, 0x80) | bit(temperature, 0x08));
        fifoModeOdr = mode == 0 ? 0 : (odr << 3) | mode;
        w(REG_FIFO_CTRL5, fifoModeOdr);
    }

    /**
     * Read FIFO_STATUS2.
     *
     * @return status byte (bit 7 watermark, 6 overrun, 5 smart-full, 4 empty)
     * @throws IOException on bus error
     */
    public int fifoStatus() throws IOException {
        return r1(REG_FIFO_STATUS2);
    }

    /**
     * Read the number of unread FIFO words (DIFF_FIFO[10:0]).
     *
     * @return unread 16-bit words
     * @throws IOException on bus error
     */
    public int fifoCount() throws IOException {
        byte[] b = connection.read(REG_FIFO_STATUS1, 2);
        return ((b[1] & 0x07) << 8) | (b[0] & 0xFF);
    }

    /**
     * Read the 10-bit FIFO_PATTERN: the index of the word the next read returns.
     *
     * @return pattern index
     * @throws IOException on bus error
     */
    public int fifoPattern() throws IOException {
        byte[] b = connection.read(REG_FIFO_STATUS3, 2);
        return ((b[1] & 0x03) << 8) | (b[0] & 0xFF);
    }

    /**
     * Read up to {@code words} 16-bit words, one word per transaction.
     *
     * @param words maximum number of words, or a negative value for every unread word
     * @return little-endian words (2 bytes each); see the spec for the data-set order
     * @throws IOException on bus error
     */
    public byte[] readFifo(int words) throws IOException {
        int n = fifoCount();
        if (words >= 0 && words < n) n = words;
        byte[] out = new byte[2 * n];
        for (int i = 0; i < n; i++) {
            byte[] b = connection.read(REG_FIFO_DATA_OUT_L, 2);
            out[2 * i] = b[0];
            out[2 * i + 1] = b[1];
        }
        return out;
    }

    /**
     * Empty the FIFO (bypass, then the configured mode again).
     *
     * @throws IOException on bus error
     */
    public void resetFifo() throws IOException {
        w(REG_FIFO_CTRL5, 0x00);
        w(REG_FIFO_CTRL5, fifoModeOdr);
    }

    // -- embedded functions ------------------------------------------------

    /**
     * Configure wake-up detection (WAKE_UP_THS, WAKE_UP_DUR, TAP_CFG).
     *
     * @param thresholdG threshold in g (resolution full scale / 64)
     * @param duration wake-up duration in ODR periods (0–3)
     * @param slopeFilter true for the slope filter, false for the high-pass filter
     * @throws IOException on bus error
     */
    public void configureWakeUp(double thresholdG, int duration, boolean slopeFilter) throws IOException {
        int code = clamp((int) Math.round(thresholdG / (fullScaleG() / 64.0)), 0, 63);
        wakeThs = (wakeThs & 0x80) | code;
        w(REG_WAKE_UP_THS, wakeThs);
        wakeDur = (wakeDur & ~0x60) | ((duration & 3) << 5);
        w(REG_WAKE_UP_DUR, wakeDur);
        writeTapCfg((tapCfg & ~0x10) | bit(!slopeFilter, 0x10) | 0x80);
    }

    /**
     * Configure free-fall detection (FREE_FALL, WAKE_UP_DUR.FF_DUR5).
     *
     * @param thresholdMg nearest of 156 / 219 / 250 / 312 / 344 / 406 / 469 / 500 mg is used
     * @param duration duration in ODR periods (0–63)
     * @throws IOException on bus error
     */
    public void configureFreeFall(int thresholdMg, int duration) throws IOException {
        int best = 0;
        for (int i = 1; i < 8; i++) {
            if (Math.abs(FF_TABLE[i] - thresholdMg) < Math.abs(FF_TABLE[best] - thresholdMg)) best = i;
        }
        int dur = clamp(duration, 0, 63);
        w(REG_FREE_FALL, ((dur & 0x1F) << 3) | best);
        wakeDur = (wakeDur & ~0x80) | bit((dur & 0x20) != 0, 0x80);
        w(REG_WAKE_UP_DUR, wakeDur);
        basicInts();
    }

    /**
     * Configure tap detection (TAP_THS_6D, TAP_CFG, INT_DUR2, WAKE_UP_THS). Use an accelerometer
     * ODR of 416 Hz or more for useful tap timing.
     *
     * @param thresholdG threshold in g (resolution full scale / 32)
     * @param axes axis mask (bit 0 X, 1 Y, 2 Z)
     * @param shock shock duration code 0–3
     * @param quiet quiet time code 0–3
     * @param duration double-tap gap code 0–15
     * @param doubleTap enable double-tap besides single-tap
     * @throws IOException on bus error
     */
    public void configureTap(double thresholdG, int axes, int shock, int quiet, int duration,
            boolean doubleTap) throws IOException {
        int code = clamp((int) Math.round(thresholdG / (fullScaleG() / 32.0)), 0, 31);
        tapThs = (tapThs & 0xE0) | code;
        w(REG_TAP_THS_6D, tapThs);
        int cfg = tapCfg & ~0x0E;
        cfg |= bit((axes & 1) != 0, 0x08) | bit((axes & 2) != 0, 0x04) | bit((axes & 4) != 0, 0x02);
        writeTapCfg(cfg | 0x80);
        w(REG_INT_DUR2, ((duration & 0x0F) << 4) | ((quiet & 3) << 2) | (shock & 3));
        wakeThs = (wakeThs & 0x3F) | bit(doubleTap, 0x80);
        w(REG_WAKE_UP_THS, wakeThs);
    }

    /**
     * Read the tap source register (clears latched flags).
     *
     * @return the tap event
     * @throws IOException on bus error
     */
    public TapStatus tapStatus() throws IOException {
        int v = r1(REG_TAP_SRC);
        int count = (v & 0x10) != 0 ? 2 : ((v & 0x20) != 0 ? 1 : 0);
        int axes = bit((v & 0x04) != 0, 1) | bit((v & 0x02) != 0, 2) | bit((v & 0x01) != 0, 4);
        return new TapStatus(count, axes, (v & 0x08) != 0);
    }

    /**
     * Configure 4D/6D orientation detection (TAP_THS_6D).
     *
     * @param thresholdDeg nearest of 80, 70, 60 or 50 degrees is used
     * @param fourD disable Z-axis detection
     * @throws IOException on bus error
     */
    public void configureOrientation(int thresholdDeg, boolean fourD) throws IOException {
        int[] table = {80, 70, 60, 50};
        int code = 0;
        for (int i = 1; i < 4; i++) {
            if (Math.abs(table[i] - thresholdDeg) < Math.abs(table[code] - thresholdDeg)) code = i;
        }
        tapThs = (tapThs & 0x1F) | (code << 5) | bit(fourD, 0x80);
        w(REG_TAP_THS_6D, tapThs);
        basicInts();
    }

    /**
     * Read the raw D6D_SRC register (clears latched flags).
     *
     * @return orientation source byte
     * @throws IOException on bus error
     */
    public int orientation() throws IOException {
        return r1(REG_D6D_SRC);
    }

    /**
     * Configure activity / inactivity (TAP_CFG.INACT_EN, WAKE_UP_DUR.SLEEP_DUR).
     *
     * @param mode 0 off, 1 accelerometer to 12.5 Hz, 2 plus gyroscope sleep, 3 plus gyroscope power-down
     * @param sleepDuration inactivity time in units of 512 / ODR (0–15)
     * @throws IOException on bus error
     * @throws IllegalArgumentException if mode is outside 0–3
     */
    public void configureInactivity(int mode, int sleepDuration) throws IOException {
        if (mode < 0 || mode > 3) throw new IllegalArgumentException("mode must be 0-3");
        wakeDur = (wakeDur & ~0x0F) | (sleepDuration & 0x0F);
        w(REG_WAKE_UP_DUR, wakeDur);
        writeTapCfg((tapCfg & ~0x60) | (mode << 5) | 0x80);
    }

    /**
     * Set TAP_CFG.INTERRUPTS_ENABLE (wake-up, free fall, tap, 6D, inactivity).
     *
     * @param enabled true to enable the basic interrupt functions
     * @throws IOException on bus error
     */
    public void enableBasicInterrupts(boolean enabled) throws IOException {
        writeTapCfg((tapCfg & ~0x80) | bit(enabled, 0x80));
    }

    /**
     * Configure the pedometer (bank A; the sensors are powered down meanwhile).
     *
     * @param threshold minimum peak threshold ths_min (0–31)
     * @param use4g process with 4 g instead of 2 g
     * @param debounceTime DEB_TIME 0–31 (× 80 ms)
     * @param debounceSteps DEB_STEP 0–7
     * @throws IOException on bus error
     */
    public void configurePedometer(int threshold, boolean use4g, int debounceTime, int debounceSteps)
            throws IOException {
        bankAWrite(BANK_A_PEDO_THS, bit(use4g, 0x80) | (threshold & 0x1F),
                BANK_A_PEDO_DEB, ((debounceTime & 0x1F) << 3) | (debounceSteps & 0x07));
    }

    /**
     * Enable the pedometer and step detector (CTRL10_C.PEDO_EN, FUNC_EN).
     *
     * @param enabled true to run the pedometer
     * @throws IOException on bus error
     */
    public void enablePedometer(boolean enabled) throws IOException {
        writeCtrl10((ctrl10 & ~0x10) | bit(enabled, 0x10));
        funcEn(FUNC_PEDO, enabled);
    }

    /**
     * Read the 16-bit step counter.
     *
     * @return steps
     * @throws IOException on bus error
     */
    public int stepCount() throws IOException {
        byte[] b = connection.read(REG_STEP_COUNTER, 2);
        return (b[0] & 0xFF) | ((b[1] & 0xFF) << 8);
    }

    /**
     * Reset the step counter (pulses CTRL10_C.PEDO_RST_STEP).
     *
     * @throws IOException on bus error
     */
    public void resetStepCount() throws IOException {
        w(REG_CTRL10_C, ctrl10 | 0x02);
        w(REG_CTRL10_C, ctrl10);
    }

    /**
     * Enable tilt detection (CTRL10_C.TILT_EN, FUNC_EN).
     *
     * @param enabled true to enable
     * @throws IOException on bus error
     */
    public void enableTilt(boolean enabled) throws IOException {
        writeCtrl10((ctrl10 & ~0x08) | bit(enabled, 0x08));
        funcEn(FUNC_TILT, enabled);
    }

    /**
     * Configure the significant-motion threshold (bank A SM_THS; the datasheet states no units).
     *
     * @param threshold threshold code 0–255
     * @throws IOException on bus error
     */
    public void configureSignificantMotion(int threshold) throws IOException {
        bankAWrite(BANK_A_SM_THS, threshold & 0xFF);
    }

    /**
     * Enable significant-motion detection (CTRL10_C.SIGN_MOTION_EN, FUNC_EN).
     *
     * @param enabled true to enable
     * @throws IOException on bus error
     */
    public void enableSignificantMotion(boolean enabled) throws IOException {
        writeCtrl10((ctrl10 & ~0x01) | bit(enabled, 0x01));
        funcEn(FUNC_SIGM, enabled);
    }

    // -- self-test ---------------------------------------------------------

    private void waitSample(int mask) throws IOException {
        long deadline = System.nanoTime() + 500_000_000L;
        while ((r1(REG_STATUS) & mask) == 0) {
            if (System.nanoTime() > deadline) throw new IOException("LSM6DSL timeout waiting for data");
            sleepMs(1);
        }
    }

    private double[] average(int reg, int mask) throws IOException {
        double[] acc = new double[3];
        for (int n = 0; n < 5; n++) {
            waitSample(mask);
            byte[] b = connection.read(reg, 6);
            for (int i = 0; i < 3; i++) acc[i] += le16(b, 2 * i);
        }
        for (int i = 0; i < 3; i++) acc[i] /= 5.0;
        return acc;
    }

    /** Per-axis output change in LSB. */
    private double[] selfTestRun(int ctrlReg, int ctrlVal, int stVal, int dataReg, int mask) throws IOException {
        w(ctrlReg, ctrlVal);
        sleepMs(100);
        waitSample(mask);
        connection.read(dataReg, 6);                // discard
        double[] off = average(dataReg, mask);
        w(REG_CTRL5_C, stVal);
        sleepMs(100);
        waitSample(mask);
        connection.read(dataReg, 6);
        double[] on = average(dataReg, mask);
        double[] delta = new double[3];
        for (int i = 0; i < 3; i++) delta[i] = Math.abs(on[i] - off[i]);
        return delta;
    }

    private SelfTestResult selfTest(int ctrlReg, int ctrlVal, int stVal, int dataReg, int mask, int saved,
            double lo, double hi, double lsb, double scale) throws IOException {
        w(REG_CTRL5_C, 0x00);
        double[] delta;
        try {
            delta = selfTestRun(ctrlReg, ctrlVal, stVal, dataReg, mask);
        } finally {
            w(REG_CTRL5_C, 0x00);
            w(ctrlReg, saved);
            sleepMs(80);
        }
        boolean pass = true;
        double[] out = new double[3];
        for (int i = 0; i < 3; i++) {
            double v = delta[i] * lsb;
            if (v < lo || v > hi) pass = false;
            out[i] = v / 1000.0 * scale;
        }
        return new SelfTestResult(pass, out);
    }

    /**
     * Run the accelerometer self-test (keep the device still).
     *
     * @return pass flag (every axis changed by 90–1700 mg) and the output change in m/s²
     * @throws IOException on bus error or timeout
     */
    public SelfTestResult selfTestAccel() throws IOException {
        return selfTest(REG_CTRL1_XL, 0x30, 0x01, REG_OUTX_L_XL, 0x01, ctrl1, 90, 1700, 0.061, G);
    }

    /**
     * Run the gyroscope self-test (keep the device still).
     *
     * @return pass flag (every axis changed by 150–700 dps) and the output change in rad/s
     * @throws IOException on bus error or timeout
     */
    public SelfTestResult selfTestGyro() throws IOException {
        return selfTest(REG_CTRL2_G, 0x5C, 0x04, REG_OUTX_L_G, 0x02, ctrl2, 150000, 700000, 70, DEG_TO_RAD);
    }

    /**
     * Soft-reset the chip and wait 35 ms; cached state returns to the reset values.
     *
     * @throws IOException on bus error or reset timeout
     */
    public void reset() throws IOException {
        softReset();
        ctrl1 = ctrl2 = ctrl4 = ctrl6 = ctrl7 = ctrl8 = ctrl10 = 0;
        ctrl3 = 0x04;
        tapCfg = tapThs = wakeThs = wakeDur = 0;
        int1 = int2 = md1 = md2 = 0;
        fifoModeOdr = 0;
        funcUsers = 0;
        accelFs = 0;
        gyroFs = 1;
    }

    // -- interrupts --------------------------------------------------------

    /**
     * Configure the interrupt pads (CTRL3_C, TAP_CFG, DRDY_PULSE_CFG, CTRL4_C).
     *
     * @param activeLow active-low polarity (H_LACTIVE)
     * @param openDrain open-drain outputs (PP_OD)
     * @param latched latched event interrupts
     * @param pulsedDataReady 75 µs data-ready pulses
     * @param allOnInt1 OR every source onto INT1 (INT2_on_INT1)
     * @throws IOException on bus error
     */
    public void configureInterruptPins(boolean activeLow, boolean openDrain, boolean latched,
            boolean pulsedDataReady, boolean allOnInt1) throws IOException {
        writeCtrl3((ctrl3 & ~0x30) | bit(activeLow, 0x20) | bit(openDrain, 0x10));
        writeTapCfg((tapCfg & ~0x01) | bit(latched, 0x01));
        w(REG_DRDY_PULSE_CFG, bit(pulsedDataReady, 0x80));
        writeCtrl4((ctrl4 & ~0x20) | bit(allOnInt1, 0x20));
    }

    /** Route info of a source: {INTx_CTRL bit, MDx_CFG bit, allowed pins (bit 0 INT1, bit 1 INT2)}. */
    private static int[] routeInfo(int source) {
        switch (source) {
            case SOURCE_DATA_READY_XL:        return new int[]{0x01, 0, 3};
            case SOURCE_DATA_READY_G:         return new int[]{0x02, 0, 3};
            case SOURCE_DATA_READY_TEMP:      return new int[]{0x04, 0, 2};
            case SOURCE_FIFO_THRESHOLD:       return new int[]{0x08, 0, 3};
            case SOURCE_FIFO_OVERRUN:         return new int[]{0x10, 0, 3};
            case SOURCE_FIFO_FULL:            return new int[]{0x20, 0, 3};
            case SOURCE_WAKE_UP:              return new int[]{0, 0x20, 3};
            case SOURCE_FREE_FALL:            return new int[]{0, 0x10, 3};
            case SOURCE_SLEEP:                return new int[]{0, 0x80, 3};
            case SOURCE_SINGLE_TAP:           return new int[]{0, 0x40, 3};
            case SOURCE_DOUBLE_TAP:           return new int[]{0, 0x08, 3};
            case SOURCE_ORIENTATION:          return new int[]{0, 0x04, 3};
            case SOURCE_TILT:                 return new int[]{0, 0x02, 3};
            case SOURCE_STEP_DETECTED:        return new int[]{0x80, 0, 1};
            case SOURCE_SIGNIFICANT_MOTION:   return new int[]{0x40, 0, 1};
            case SOURCE_STEP_OVERFLOW:        return new int[]{0x40, 0, 2};
            default:                          return null;
        }
    }

    private int[] route(int source, int pin, boolean on) throws IOException {
        int[] info = routeInfo(source);
        if (info == null) throw new IllegalArgumentException("unknown interrupt source 0x" + Integer.toHexString(source));
        if (pin < 1 || pin > 2 || (info[2] & (1 << (pin - 1))) == 0) {
            throw new IllegalArgumentException("source 0x" + Integer.toHexString(source) + " cannot be routed to INT" + pin);
        }
        int mask = info[0] != 0 ? info[0] : info[1];
        if (info[0] != 0) {
            if (pin == 1) { int1 = on ? (int1 | mask) : (int1 & ~mask); w(REG_INT1_CTRL, int1); }
            else { int2 = on ? (int2 | mask) : (int2 & ~mask); w(REG_INT2_CTRL, int2); }
        } else {
            if (pin == 1) { md1 = on ? (md1 | mask) : (md1 & ~mask); w(REG_MD1_CFG, md1); }
            else { md2 = on ? (md2 | mask) : (md2 & ~mask); w(REG_MD2_CFG, md2); }
        }
        return info;
    }

    /**
     * Route one interrupt source to INT1 or INT2.
     *
     * @param source one {@code SOURCE_*} constant
     * @param pin 1 for INT1, 2 for INT2
     * @throws IOException on bus error
     * @throws IllegalArgumentException for an unknown source or a pin the source cannot use
     */
    public void enableInterrupt(int source, int pin) throws IOException {
        int[] info = route(source, pin, true);
        if (info[1] != 0) basicInts();
    }

    /**
     * Remove one interrupt source from INT1 or INT2.
     *
     * @param source one {@code SOURCE_*} constant
     * @param pin 1 for INT1, 2 for INT2
     * @throws IOException on bus error
     * @throws IllegalArgumentException for an unknown source or a pin the source cannot use
     */
    public void disableInterrupt(int source, int pin) throws IOException {
        route(source, pin, false);
        if (md1 == 0 && md2 == 0) enableBasicInterrupts(false);
    }

    /**
     * Read the status and source registers (clearing latched flags).
     *
     * @return combined status using the {@code SOURCE_*} bit layout
     * @throws IOException on bus error
     */
    public int pollInterrupt() throws IOException {
        byte[] src = connection.read(REG_WAKE_UP_SRC, 4);   // WAKE_UP_SRC, TAP_SRC, D6D_SRC, STATUS_REG
        int fifo = r1(REG_FIFO_STATUS2);
        int fn = r1(REG_FUNC_SRC1);
        int wu = src[0] & 0xFF;
        int tap = src[1] & 0xFF;
        int d6d = src[2] & 0xFF;
        int status = src[3] & 0x07;
        if ((fifo & 0x80) != 0) status |= SOURCE_FIFO_THRESHOLD;
        if ((fifo & 0x40) != 0) status |= SOURCE_FIFO_OVERRUN;
        if ((fifo & 0x20) != 0) status |= SOURCE_FIFO_FULL;
        if ((wu & 0x08) != 0) status |= SOURCE_WAKE_UP;
        if ((wu & 0x20) != 0) status |= SOURCE_FREE_FALL;
        if ((wu & 0x10) != 0) status |= SOURCE_SLEEP;
        if ((tap & 0x20) != 0) status |= SOURCE_SINGLE_TAP;
        if ((tap & 0x10) != 0) status |= SOURCE_DOUBLE_TAP;
        if ((d6d & 0x40) != 0) status |= SOURCE_ORIENTATION;
        if ((fn & 0x20) != 0) status |= SOURCE_TILT;
        if ((fn & 0x10) != 0) status |= SOURCE_STEP_DETECTED;
        if ((fn & 0x40) != 0) status |= SOURCE_SIGNIFICANT_MOTION;
        if ((fn & 0x08) != 0) status |= SOURCE_STEP_OVERFLOW;
        return status;
    }

    /**
     * Subscribe to rising edges on the connection's interrupt pin (a 5 ms polling thread when none
     * is attached). The callback receives the {@link #pollInterrupt()} status for a non-zero status.
     *
     * @param callback called with the combined interrupt status
     */
    public void onInterrupt(IntConsumer callback) {
        offInterrupt();
        this.callback = callback;
        InputPin pin = connection.intPin();
        if (pin != null) {
            intPin = pin;
            pin.onEdge(edgeHandler, EdgeTrigger.RISING);
        } else {
            startPolling();
        }
    }

    /** Unsubscribe and stop the interrupt delivery. */
    public void offInterrupt() {
        callback = null;
        if (intPin != null) {
            intPin.offEdge(edgeHandler);
            intPin = null;
        }
        polling = false;
        if (pollThread != null) {
            pollThread.interrupt();
            pollThread = null;
        }
    }

    private void startPolling() {
        polling = true;
        pollThread = new Thread(() -> {
            while (polling) {
                handleEdge();
                try {
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }, "lsm6dsl-poll");
        pollThread.setDaemon(true);
        pollThread.start();
    }

    private void handleEdge() {
        try {
            int status = pollInterrupt();
            IntConsumer cb = callback;
            if (status != 0 && cb != null) cb.accept(status);
        } catch (IOException ignored) {
            // bus error; wait for the next edge/tick rather than propagating
        }
    }
}
