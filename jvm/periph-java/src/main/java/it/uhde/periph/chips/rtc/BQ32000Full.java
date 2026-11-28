package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * BQ32000 full driver — extends {@link BQ32000Minimal} with the oscillator-fail flag, oscillator
 * stop/start, the century bits, ppm calibration, the {@code IRQ} level and calibration test
 * signal, the trickle charger and raw register access.
 *
 * <p>{@code IRQ} is an open-drain output, not an interrupt: the chip has no alarms or timers.
 * Its pull-up must go to {@code VCC}.
 */
public class BQ32000Full extends BQ32000Minimal {

    /** Lowest accepted {@link #setCalibration(double)} value in ppm (reachable −126.1 plus rounding margin). */
    public static final double CALIBRATION_MIN_PPM = -126.5;
    /** Highest accepted {@link #setCalibration(double)} value in ppm (reachable +63.1 plus rounding margin). */
    public static final double CALIBRATION_MAX_PPM = 63.5;

    private static final int REG_SF_KEY1 = 0x20;
    private static final int REG_SF_KEY2 = 0x21;
    private static final int REG_SFR     = 0x22;
    private static final int SF_KEY1     = 0x5E;
    private static final int SF_KEY2     = 0xC7;

    private static final int SECONDS_STOP  = 0x80;
    private static final int MINUTES_OF    = 0x80;
    private static final int HOURS_CENT_EN = 0x80;
    private static final int HOURS_CENT    = 0x40;

    private static final int CFG1_OUT = 0x80;
    private static final int CFG1_FT  = 0x40;
    private static final int CFG1_S   = 0x20;
    private static final int CFG1_CAL = 0x1F;

    private static final int TCH2_SWITCH   = 0x20;
    private static final int CFG2_TCFE     = 0x40;
    private static final int CFG2_MASK     = 0x4F; // TCFE | TCHE[3:0]
    private static final int TCHE_ACTIVE   = 0x05;
    private static final int TCHE_INACTIVE = 0x0A;

    private static final int SFR_FTF = 0x01;

    // ppm per CAL step: S = 0 slows the RTC (+), S = 1 speeds it up (−).
    private static final double PPM_PER_STEP_SLOW = 1e6 / 491520.0;
    private static final double PPM_PER_STEP_FAST = 1e6 / 245760.0;

    /**
     * Century bits of {@code CENT_HOURS}.
     *
     * @param enabled {@code CENT_EN} — century tracking on
     * @param century {@code CENT} bit, 0 or 1
     */
    public record Century(boolean enabled, int century) {}

    /**
     * Construct the driver. See {@link BQ32000Minimal#BQ32000Minimal(RegisterConnection)}.
     *
     * @param connection configured I²C connection bound to address 0x68
     * @throws IOException on bus error
     */
    public BQ32000Full(RegisterConnection connection) throws IOException {
        super(connection);
    }

    /**
     * Convert a {@code CAL_CFG1} value into the calibration adjustment.
     *
     * @param calCfg1 {@code CAL_CFG1} byte (only {@code S} and {@code CAL} are used)
     * @return adjustment in ppm (positive slows the RTC, negative speeds it up)
     */
    public static double calibrationToPpm(int calCfg1) {
        int cal = calCfg1 & CFG1_CAL;
        return (calCfg1 & CFG1_S) != 0 ? -cal * PPM_PER_STEP_FAST : cal * PPM_PER_STEP_SLOW;
    }

    /**
     * {@code S} and {@code CAL} bits ({@code S << 5 | CAL}) for the nearest achievable adjustment.
     *
     * @param ppm requested adjustment, −126.5…+63.5 (positive slows the RTC)
     * @return the bits for {@code CAL_CFG1}
     * @throws IllegalArgumentException outside the accepted range
     */
    public static int ppmToCalibration(double ppm) {
        if (!(ppm >= CALIBRATION_MIN_PPM && ppm <= CALIBRATION_MAX_PPM)) {
            throw new IllegalArgumentException("ppm must be -126.5..+63.5");
        }
        if (ppm >= 0) return Math.min((int) (ppm / PPM_PER_STEP_SLOW + 0.5), 31);
        int cal = Math.min((int) (-ppm / PPM_PER_STEP_FAST + 0.5), 31);
        return cal == 0 ? 0 : CFG1_S | cal;
    }

    /**
     * Read the oscillator-fail flag ({@code MINUTES.OF}).
     *
     * @return true after the first power-up or an oscillator interruption — the time is invalid
     *         until {@link #setDatetime} or {@link #clearOscillatorFail()}
     * @throws IOException on bus error
     */
    public boolean oscillatorFailed() throws IOException {
        return (readReg(REG_MINUTES) & MINUTES_OF) != 0;
    }

    /**
     * Clear {@code OF} (read-modify-write of {@code MINUTES}, keeping the minutes value).
     *
     * @throws IOException on bus error
     */
    public void clearOscillatorFail() throws IOException {
        update(REG_MINUTES, MINUTES_OF, 0);
    }

    /**
     * Stop the oscillator ({@code SECONDS.STOP}=1); the clock no longer advances.
     *
     * @throws IOException on bus error
     */
    public void stopOscillator() throws IOException {
        update(REG_SECONDS, 0, SECONDS_STOP);
    }

    /**
     * Start the oscillator ({@code SECONDS.STOP}=0). After the very first power application call
     * {@link #stopOscillator()} then this once to make sure the oscillator runs.
     *
     * @throws IOException on bus error
     */
    public void startOscillator() throws IOException {
        update(REG_SECONDS, SECONDS_STOP, 0);
    }

    /**
     * Write the century bits of {@code CENT_HOURS}, keeping the hours.
     *
     * @param enable  true enables century tracking ({@code CENT} toggles on 99 → 00)
     * @param century century bit, 0 or 1 (meaning is user-defined)
     * @throws IOException on bus error
     */
    public void setCentury(boolean enable, int century) throws IOException {
        int bits = (enable ? HOURS_CENT_EN : 0) | (century != 0 ? HOURS_CENT : 0);
        update(REG_CENT_HOURS, HOURS_CENT_EN | HOURS_CENT, bits);
    }

    /**
     * Read the century bits.
     *
     * @return {@code CENT_EN} and the {@code CENT} bit
     * @throws IOException on bus error
     */
    public Century getCentury() throws IOException {
        int reg = readReg(REG_CENT_HOURS);
        return new Century((reg & HOURS_CENT_EN) != 0, (reg & HOURS_CENT) != 0 ? 1 : 0);
    }

    /**
     * Set the calibration to the nearest achievable adjustment; {@code OUT} and {@code FT} are
     * kept. Positive values slow the RTC ({@code S}=0, ≈ 2.03 ppm per step, up to +63.1),
     * negative values speed it up ({@code S}=1, ≈ 4.07 ppm per step, down to −126.1).
     *
     * @param ppm adjustment in ppm, −126.5…+63.5
     * @throws IllegalArgumentException outside the accepted range
     * @throws IOException on bus error
     */
    public void setCalibration(double ppm) throws IOException {
        int bits = ppmToCalibration(ppm);
        update(REG_CAL_CFG1, CFG1_S | CFG1_CAL, bits);
    }

    /**
     * Read the current calibration adjustment.
     *
     * @return adjustment in ppm (positive slows the RTC)
     * @throws IOException on bus error
     */
    public double getCalibration() throws IOException {
        return calibrationToPpm(readReg(REG_CAL_CFG1));
    }

    /**
     * Drive {@code IRQ} as a static level ({@code FT}=0, {@code OUT}=level).
     *
     * @param level true releases the open-drain output (high via the pull-up), false pulls it low
     * @throws IOException on bus error
     */
    public void setIrq(boolean level) throws IOException {
        update(REG_CAL_CFG1, CFG1_FT | CFG1_OUT, level ? CFG1_OUT : 0);
    }

    /**
     * Output the calibration test signal on {@code IRQ}, or turn it off. 512 Hz excludes the ppm
     * adjustment; 1 Hz includes it. {@code SFR.FTF} is written through the special-function key
     * sequence (0x5E to 0x20, 0xC7 to 0x21).
     *
     * @param hz 512, 1, or {@code null} to return {@code IRQ} to the {@code OUT} level
     * @throws IllegalArgumentException for other values
     * @throws IOException on bus error
     */
    public void setCalibrationOutput(Integer hz) throws IOException {
        if (hz == null) {
            update(REG_CAL_CFG1, CFG1_FT, 0);
            return;
        }
        if (hz != 512 && hz != 1) throw new IllegalArgumentException("hz must be 512, 1 or null");
        writeReg(REG_SF_KEY1, SF_KEY1);
        writeReg(REG_SF_KEY2, SF_KEY2);
        writeReg(REG_SFR, hz == 1 ? SFR_FTF : 0);
        update(REG_CAL_CFG1, 0, CFG1_FT);
    }

    /**
     * Enable the trickle charger ({@code TCHE}=0x5, {@code TCH2}=1, {@code TCFE}=fetBypass).
     * Only for a supercap or a suitable rechargeable cell — never a primary coin cell. Reserved
     * bits of {@code TCH2} and {@code CFG2} are preserved.
     *
     * @param fetBypass true also closes the FET bypass switch ({@code TCFE})
     * @throws IOException on bus error
     */
    public void enableTrickleCharge(boolean fetBypass) throws IOException {
        update(REG_CFG2, CFG2_MASK, TCHE_ACTIVE | (fetBypass ? CFG2_TCFE : 0));
        update(REG_TCH2, 0, TCH2_SWITCH);
    }

    /**
     * Disable the trickle charger ({@code TCHE}=0xA, {@code TCH2}=0, {@code TCFE}=0).
     *
     * @throws IOException on bus error
     */
    public void disableTrickleCharge() throws IOException {
        update(REG_CFG2, CFG2_MASK, TCHE_INACTIVE);
        update(REG_TCH2, TCH2_SWITCH, 0);
    }

    /**
     * Read one register.
     *
     * @param reg register address 0x00–0x09
     * @return register value 0–255
     * @throws IllegalArgumentException if {@code reg} is outside 0x00–0x09
     * @throws IOException on bus error
     */
    public int readRegister(int reg) throws IOException {
        checkReg(reg);
        return readReg(reg);
    }

    /**
     * Write one register. For {@code TCH2} (0x08) only bit 5 and for {@code CFG2} (0x09) only
     * bits 6 and 3:0 are taken from {@code value}; the reserved bits keep their read values.
     *
     * @param reg   register address 0x00–0x09
     * @param value register value 0–255
     * @throws IllegalArgumentException if {@code reg} is outside 0x00–0x09
     * @throws IOException on bus error
     */
    public void writeRegister(int reg, int value) throws IOException {
        checkReg(reg);
        if (reg == REG_TCH2) update(reg, TCH2_SWITCH, value & TCH2_SWITCH);
        else if (reg == REG_CFG2) update(reg, CFG2_MASK, value & CFG2_MASK);
        else writeReg(reg, value);
    }

    private static void checkReg(int reg) {
        if (reg < 0 || reg > REG_CFG2) throw new IllegalArgumentException("reg must be 0x00-0x09");
    }
}
