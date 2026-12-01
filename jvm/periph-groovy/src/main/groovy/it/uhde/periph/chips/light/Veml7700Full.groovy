package it.uhde.periph.chips.light
import groovy.transform.CompileStatic

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException
/**
 * VEML7700 full interface — extends {@link Veml7700Minimal} with the raw and WHITE channels,
 * gain, integration time, persistence, the threshold window and its flags, power saving,
 * shutdown/wake, the device ID and auto-ranging. Configuration writes go through a shadow of
 * ALS_CONF_0 so unrelated fields are preserved.
 */
@CompileStatic
class Veml7700Full extends Veml7700Minimal {

    /** ALS_INT bit 15: low threshold exceeded. */
    public static final int FLAG_LOW = 0x8000

    /** ALS_INT bit 14: high threshold exceeded. */
    public static final int FLAG_HIGH = 0x4000

    /** Lower count limit of {@link #autoRange()}. */
    public static final int AUTO_LOW = 1000

    /** Upper count limit of {@link #autoRange()}. */
    public static final int AUTO_HIGH = 30000

    private static final int GAIN_SHIFT = 11
    private static final int GAIN_MASK = 0x1800
    private static final int IT_SHIFT = 6
    private static final int IT_MASK = 0x03C0
    private static final int PERS_SHIFT = 4
    private static final int PERS_MASK = 0x0030
    private static final int INT_EN = 0x0002
    private static final int SD = 0x0001

    /** Gain by ALS_GAIN code. */
    private static final double[] GAINS = [1.0d, 2.0d, 0.125d, 0.25d] as double[]
    /** Integration times in ms and their ALS_IT codes. */
    private static final int[] IT_MS = [25, 50, 100, 200, 400, 800] as int[]
    private static final int[] IT_CODES = [0b1100, 0b1000, 0b0000, 0b0001, 0b0010, 0b0011] as int[]
    private static final int[] PERSISTENCE = [1, 2, 4, 8] as int[]
    /** Auto-range ladder, least to most sensitive: {gain, integration time ms}. */
    private static final double[][] LADDER = [
        [0.125d, 25d], [0.25d, 25d], [1d, 25d], [2d, 25d], [2d, 50d], [2d, 100d], [2d, 200d], [2d, 400d], [2d, 800d],
    ] as double[][]

    /**
     * Threshold window in raw counts.
     *
     * @param low  ALS_WL
     * @param high ALS_WH
     */
    static record Thresholds(int low, int high) {}

    /**
     * Construct the driver and run the Minimal initialization sequence.
     *
     * @param connection I²C register connection bound to the device (0x10)
     * @throws IOException on bus error or an unexpected ID
     */
    public Veml7700Full(RegisterConnection connection) throws IOException {
        super(connection)
    }

    private void updateConf(int mask, int value) throws IOException {
        conf = (conf & ~mask) | (value & mask)
        writeWord(REG_ALS_CONF_0, conf)
    }

    private static int indexOf(double[] values, double v) {
        for (int i = 0; i < values.length; i++) { if (values[i] == v) return i }
        return -1
    }

    private static int indexOf(int[] values, int v) {
        for (int i = 0; i < values.length; i++) { if (values[i] == v) return i }
        return -1
    }

    private void apply(double newGain, int newItMs) throws IOException {
        int g = indexOf(GAINS, newGain)
        int t = indexOf(IT_MS, newItMs)
        updateConf(GAIN_MASK | IT_MASK, (g << GAIN_SHIFT) | (IT_CODES[t] << IT_SHIFT))
        gainValue = newGain
        itMs = newItMs
        sleepIntegration(newItMs, 2)
    }

    /**
     * Read the raw ALS count.
     *
     * @return ALS count (0–65535)
     * @throws IOException on bus error
     */
    public int readRaw() throws IOException {
        return readWord(REG_ALS)
    }

    /**
     * Read the WHITE channel.
     *
     * @return WHITE count (0–65535); no lux conversion is specified
     * @throws IOException on bus error
     */
    public int readWhite() throws IOException {
        return readWord(REG_WHITE)
    }

    /**
     * Resolution for the current gain and integration time.
     *
     * @return lx per ALS count
     */
    public double resolution() {
        return resolutionFor(gainValue, itMs)
    }

    /**
     * Set ALS_GAIN and wait two integration times.
     *
     * @param gain 0.125 (×1/8), 0.25 (×1/4), 1 or 2
     * @throws IOException on bus error
     * @throws IllegalArgumentException for other values
     */
    public void setGain(double gain) throws IOException {
        if (indexOf(GAINS, gain) < 0) throw new IllegalArgumentException("gain must be 0.125, 0.25, 1 or 2")
        apply(gain, itMs)
    }

    /**
     * Current ALS gain.
     *
     * @return 0.125, 0.25, 1 or 2
     */
    public double getGain() {
        return gainValue
    }

    /**
     * Set ALS_IT and wait two integration times.
     *
     * @param ms 25, 50, 100, 200, 400 or 800
     * @throws IOException on bus error
     * @throws IllegalArgumentException for other values
     */
    public void setIntegrationTime(int ms) throws IOException {
        if (indexOf(IT_MS, ms) < 0) throw new IllegalArgumentException("ms must be 25, 50, 100, 200, 400 or 800")
        apply(gainValue, ms)
    }

    /**
     * Current integration time.
     *
     * @return 25, 50, 100, 200, 400 or 800 ms
     */
    public int getIntegrationTime() {
        return itMs
    }

    /**
     * Set how many consecutive crossings set a threshold flag (ALS_PERS).
     *
     * @param count 1, 2, 4 or 8
     * @throws IOException on bus error
     * @throws IllegalArgumentException for other values
     */
    public void setPersistence(int count) throws IOException {
        int code = indexOf(PERSISTENCE, count)
        if (code < 0) throw new IllegalArgumentException("count must be 1, 2, 4 or 8")
        updateConf(PERS_MASK, code << PERS_SHIFT)
    }

    /**
     * Set the threshold window (ALS_WL / ALS_WH) in raw counts.
     *
     * @param low  low threshold, 0–65535
     * @param high high threshold, 0–65535
     * @throws IOException on bus error
     * @throws IllegalArgumentException if a threshold is outside 0–65535
     */
    public void setThresholds(int low, int high) throws IOException {
        if (low < 0 || low > 0xFFFF || high < 0 || high > 0xFFFF) {
            throw new IllegalArgumentException("thresholds must be 0-65535")
        }
        writeWord(REG_ALS_WL, low)
        writeWord(REG_ALS_WH, high)
    }

    /**
     * Read the threshold window.
     *
     * @return low and high thresholds in raw counts
     * @throws IOException on bus error
     */
    public Thresholds getThresholds() throws IOException {
        return new Thresholds(readWord(REG_ALS_WL), readWord(REG_ALS_WH))
    }

    /**
     * Enable or disable the threshold flags (ALS_INT_EN).
     *
     * @param enable true to set flags in ALS_INT on threshold crossings
     * @throws IOException on bus error
     */
    public void enableThresholdFlags(boolean enable) throws IOException {
        updateConf(INT_EN, enable ? INT_EN : 0)
    }

    /**
     * Read the threshold flags (ALS_INT).
     *
     * @return {@link #FLAG_LOW} (0x8000) and/or {@link #FLAG_HIGH} (0x4000)
     * @throws IOException on bus error
     */
    public int readInterruptFlags() throws IOException {
        return readWord(REG_ALS_INT) & (FLAG_LOW | FLAG_HIGH)
    }

    /**
     * Configure power saving (POWER_SAVING). Modes 1–4 lengthen the refresh time (600–4100 ms at
     * 100 ms integration time) and lower the supply current.
     *
     * @param mode   1, 2, 3 or 4
     * @param enable true to enable power saving
     * @throws IOException on bus error
     * @throws IllegalArgumentException if {@code mode} is outside 1–4
     */
    public void setPowerSaving(int mode, boolean enable) throws IOException {
        if (mode < 1 || mode > 4) throw new IllegalArgumentException("mode must be 1-4")
        writeWord(REG_POWER_SAVING, ((mode - 1) << 1) | (enable ? 1 : 0))
    }

    /**
     * Enable power saving in the given mode.
     *
     * @param mode 1, 2, 3 or 4
     * @throws IOException on bus error
     * @throws IllegalArgumentException if {@code mode} is outside 1–4
     */
    public void setPowerSaving(int mode) throws IOException {
        setPowerSaving(mode, true)
    }

    /**
     * Shut the sensor down (ALS_SD = 1, 0.5 µA); the last data stays readable.
     *
     * @throws IOException on bus error
     */
    public void shutdown() throws IOException {
        updateConf(SD, SD)
    }

    /**
     * Power the sensor on (ALS_SD = 0) and wait one integration time.
     *
     * @throws IOException on bus error
     */
    public void wake() throws IOException {
        updateConf(SD, 0)
        sleepIntegration(itMs, 1)
    }

    /**
     * Read the ID register.
     *
     * @return 0xC481 for the 0x10 part (low byte 0x81 = device ID)
     * @throws IOException on bus error
     */
    public int readId() throws IOException {
        return readWord(REG_ID)
    }

    /**
     * Pick a gain/integration time that keeps the count in 1000–30000.
     *
     * <p>Reads at the current setting; if the count is outside the window, steps along the ladder
     * ×1/8 @ 25 ms, ×1/4 @ 25 ms, ×1 @ 25 ms, ×2 @ 25 … 800 ms (waiting two integration times per
     * step) until the count fits or the end of the ladder is reached.
     *
     * @return illuminance in lux at the final setting
     * @throws IOException on bus error
     */
    public double autoRange() throws IOException {
        int raw = readRaw()
        for (int i = 0; i < LADDER.length; i++) {
            double sensitivity = gainValue * itMs
            double[] step = null
            if (raw < AUTO_LOW) {
                for (double[] s : LADDER) {
                    if (s[0] * s[1] > sensitivity) { step = s; break }
                }
            } else if (raw > AUTO_HIGH) {
                for (int k = LADDER.length - 1; k >= 0; k--) {
                    if (LADDER[k][0] * LADDER[k][1] < sensitivity) { step = LADDER[k]; break }
                }
            }
            if (step == null) break
            apply(step[0], (int) step[1])
            raw = readRaw()
        }
        return raw * resolution()
    }
}
