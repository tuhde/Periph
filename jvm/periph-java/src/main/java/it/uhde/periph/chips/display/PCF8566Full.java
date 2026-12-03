package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * PCF8566 — full driver: extends {@link PCF8566Minimal} with display enable, drive mode and
 * bias, power-saving mode, blinking, RAM bank selection and device select for cascaded drivers.
 *
 * <p>Every mode-set command is rebuilt from the driver's copy of E, LP, bias and drive mode, so
 * changing one field keeps the others.
 */
public class PCF8566Full extends PCF8566Minimal {

    /** Blink off. */
    public static final int BLINK_OFF    = 0;
    /** Blink at about 2 Hz. */
    public static final int BLINK_2_HZ   = 1;
    /** Blink at about 1 Hz. */
    public static final int BLINK_1_HZ   = 2;
    /** Blink at about 0.5 Hz. */
    public static final int BLINK_0_5_HZ = 3;
    /** 1/3 bias. */
    public static final int BIAS_1_3 = 0;
    /** 1/2 bias. */
    public static final int BIAS_1_2 = 1;

    private boolean enabled = true;
    private boolean powerSaving = false;
    private int bias = BIAS_1_3;

    /**
     * Creates the driver and runs the initialization sequence (see {@link PCF8566Minimal}).
     *
     * @param connection plain I2C connection bound to 0x3E or 0x3F
     * @throws IOException on I2C error
     */
    public PCF8566Full(Connection connection) throws IOException {
        super(connection);
    }

    private void sendMode() throws IOException {
        int mode = CMD_MODE_SET | MODE_CODES[backplanes];
        if (powerSaving) mode |= MODE_LP;
        if (enabled) mode |= MODE_E;
        if (bias == BIAS_1_2) mode |= MODE_B;
        writeCmd(mode);
    }

    /**
     * Enables the display (mode set with E = 1).
     *
     * @throws IOException on I2C error
     */
    public void enable() throws IOException {
        enabled = true;
        sendMode();
    }

    /**
     * Blanks the display (E = 0); the RAM contents are kept.
     *
     * @throws IOException on I2C error
     */
    public void disable() throws IOException {
        enabled = false;
        sendMode();
    }

    /**
     * Sets the drive mode and bias; display enable and power-saving are kept.
     *
     * @param backplanes 1 (static), 2 (1:2), 3 (1:3) or 4 (1:4 multiplex)
     * @param bias       {@link #BIAS_1_3} or {@link #BIAS_1_2}
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if an argument is out of range
     */
    public void setMode(int backplanes, int bias) throws IOException {
        if (backplanes < 1 || backplanes > 4) throw new IllegalArgumentException("backplanes must be 1..4");
        if (bias != BIAS_1_3 && bias != BIAS_1_2) throw new IllegalArgumentException("bias must be 0 or 1");
        this.backplanes = backplanes;
        this.bias = bias;
        sendMode();
    }

    /**
     * Sets the drive mode with 1/3 bias.
     *
     * @param backplanes 1 (static), 2 (1:2), 3 (1:3) or 4 (1:4 multiplex)
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if {@code backplanes} is out of range
     */
    public void setMode(int backplanes) throws IOException {
        setMode(backplanes, BIAS_1_3);
    }

    /**
     * Switches power-saving mode (LP bit) on or off.
     *
     * @param on true for power-saving mode, false for normal mode
     * @throws IOException on I2C error
     */
    public void setPowerSaving(boolean on) throws IOException {
        powerSaving = on;
        sendMode();
    }

    /**
     * Sets blinking.
     *
     * @param frequency     0 = off, 1 ≈ 2 Hz, 2 ≈ 1 Hz, 3 ≈ 0.5 Hz (at 200 kHz)
     * @param alternateBank alternate-RAM-bank blinking (static and 1:2 only)
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if {@code frequency} is outside 0–3
     */
    public void setBlink(int frequency, boolean alternateBank) throws IOException {
        if (frequency < 0 || frequency > 3) throw new IllegalArgumentException("frequency must be 0..3");
        writeCmd(CMD_BLINK | (alternateBank ? 0x04 : 0) | frequency);
    }

    /**
     * Sets blinking without alternate-bank mode.
     *
     * @param frequency 0 = off, 1 ≈ 2 Hz, 2 ≈ 1 Hz, 3 ≈ 0.5 Hz (at 200 kHz)
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if {@code frequency} is outside 0–3
     */
    public void setBlink(int frequency) throws IOException {
        setBlink(frequency, false);
    }

    /**
     * Selects the RAM bank written to and the bank displayed (static and 1:2 only).
     *
     * @param inputBank  0 or 1: bank that stores arriving display data
     * @param outputBank 0 or 1: bank that is displayed
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if a bank is not 0 or 1
     */
    public void setBank(int inputBank, int outputBank) throws IOException {
        if ((inputBank & ~1) != 0 || (outputBank & ~1) != 0) throw new IllegalArgumentException("bank must be 0 or 1");
        writeCmd(CMD_BANK_SELECT | (inputBank << 1) | outputBank);
    }

    /**
     * Sets the subaddress counter (cascaded drivers).
     *
     * @param subaddress 0–7; must match the A0–A2 pins of the target device
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if {@code subaddress} is outside 0–7
     */
    public void deviceSelect(int subaddress) throws IOException {
        if (subaddress < 0 || subaddress > 7) throw new IllegalArgumentException("subaddress must be 0..7");
        writeCmd(CMD_DEVICE_SELECT | subaddress);
    }

    /**
     * Returns the RAM columns one data byte covers in the current mode.
     *
     * @return 8 (static), 4 (1:2), 3 (1:3) or 2 (1:4)
     */
    public int columnsPerByte() {
        return COLUMNS_PER_BYTE[backplanes];
    }
}
