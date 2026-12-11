package it.uhde.periph.chips.light

import groovy.transform.CompileStatic

import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * VCNL4040 full interface — extends {@link Vcnl4040Minimal} with the raw ALS and white
 * channels, ALS and PS configuration, thresholds, cancellation, active-force and
 * logic-output modes, power control, status and interrupt delivery.
 *
 * <p>Fields that share a word (0x03, 0x04) are changed by read-modify-write.
 */
@CompileStatic
class Vcnl4040Full extends Vcnl4x00Full {

    /** 7-bit I²C address (fixed). */
    public static final int DEFAULT_ADDRESS = Vcnl4040Minimal.DEFAULT_ADDRESS
    /** Value of the ID register. */
    public static final int DEVICE_ID = Vcnl4040Minimal.DEVICE_ID
    /** INT_FLAG bit: the PS entered protection mode. */
    public static final int FLAG_PROTECTION = Vcnl4040Minimal.FLAG_PROTECTION

    private static final int WHITE_EN = 0x8000 // active low: 0 = white channel enabled

    /**
     * Construct the driver and run the initialization sequence (see {@link Vcnl4040Minimal}).
     *
     * @param connection I²C register connection bound to the device (0x60)
     * @throws IOException on bus error or an unexpected ID
     */
    public Vcnl4040Full(RegisterConnection connection) throws IOException {
        super(connection)
    }

    @Override
    protected Chip chip() {
        return Vcnl4040Minimal.CHIP
    }

    /**
     * ALS resolution of an integration time; see {@link Vcnl4040Minimal#alsSensitivity}.
     *
     * @param milliseconds 80, 160, 320 or 640
     * @return lx per count
     */
    public static double alsSensitivity(int milliseconds) {
        return Vcnl4040Minimal.alsSensitivity(milliseconds)
    }

    /**
     * Maximum ALS detection range; see {@link Vcnl4040Minimal#alsMaxRange}.
     *
     * @param milliseconds 80, 160, 320 or 640
     * @return range in lx
     */
    public static double alsMaxRange(int milliseconds) {
        return Vcnl4040Minimal.alsMaxRange(milliseconds)
    }

    /**
     * Enable or disable sunlight cancellation (PS_SC_EN).
     *
     * @param on true enables it
     * @throws IOException on bus error
     */
    public void setPsSunlightCancel(boolean on) throws IOException {
        setBit(REG_PS_CONF3_MS, PS_SC_EN, on)
    }

    /**
     * Enable or disable the white channel (WHITE_EN is active low: true writes 0).
     *
     * @param on true enables it
     * @throws IOException on bus error
     */
    public void setWhiteChannel(boolean on) throws IOException {
        setBit(REG_PS_CONF3_MS, WHITE_EN, !on)
    }
}
