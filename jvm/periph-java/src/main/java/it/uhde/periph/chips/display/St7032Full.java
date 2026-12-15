package it.uhde.periph.chips.display;

import it.uhde.periph.connection.CharLcdConnection;

import java.io.IOException;

/**
 * ST7032 character LCD controller — full driver.
 *
 * <p>Extends {@link St7032Minimal} with 1 or 2 lines of 8 or 16 columns at 3.3 V or 5 V,
 * display control (on/off, cursor, blink, entry mode, shift), contrast, booster, follower,
 * bias, oscillator frequency, custom characters (CGRAM), double height, ICON RAM and raw
 * instructions.
 */
public class St7032Full extends St7032Minimal {

    /** 3.3 V supply, booster on. */
    public static final int SUPPLY_3V3 = 0;
    /** 5 V supply, booster off. */
    public static final int SUPPLY_5V = 1;

    /**
     * Construct a 2 x 16, 3.3 V driver and run the initialisation sequence.
     *
     * @param connection link to the controller
     * @throws IOException on bus error
     */
    public St7032Full(CharLcdConnection connection) throws IOException {
        this(connection, 2, 16, SUPPLY_3V3, -1);
    }

    /**
     * Construct the driver and run the initialisation sequence of the preset.
     *
     * @param connection link to the controller
     * @param lines      1 or 2
     * @param columns    8 or 16
     * @param supply     {@link #SUPPLY_3V3} (booster on) or {@link #SUPPLY_5V} (booster off)
     * @param contrast   contrast C5..C0 0..63, or -1 for the preset of the supply
     * @throws IllegalArgumentException for unsupported lines, columns or supply
     * @throws IOException              on bus error
     */
    public St7032Full(CharLcdConnection connection, int lines, int columns, int supply, int contrast)
            throws IOException {
        super(connection, lines, columns, supply, contrast);
    }

    private void setDisplayBit(int mask, boolean on) throws IOException {
        display = on ? (display | mask) : (display & ~mask);
        display = (display & 0x07) | CMD_DISPLAY;
        instr(display);
    }

    /**
     * Turn the display on or off (the DDRAM content is kept).
     *
     * @param on {@code true} = display on
     * @throws IOException on bus error
     */
    public void display(boolean on) throws IOException {
        setDisplayBit(0x04, on);
    }

    /**
     * Show or hide the underline cursor and the blinking block.
     *
     * @param on    underline cursor
     * @param blink blinking character block
     * @throws IOException on bus error
     */
    public void cursor(boolean on, boolean blink) throws IOException {
        setDisplayBit(0x02, on);
        setDisplayBit(0x01, blink);
    }

    /**
     * Set the entry mode: cursor direction and display shift on write.
     *
     * @param increment {@code true} = cursor moves right (address + 1), {@code false} = left
     * @param shift     {@code true} = shift the display on every write
     * @throws IOException on bus error
     */
    public void setEntryMode(boolean increment, boolean shift) throws IOException {
        entry = CMD_ENTRY | (increment ? 2 : 0) | (shift ? 1 : 0);
        instr(entry);
    }

    /**
     * Shift the cursor one position.
     *
     * @param right {@code true} = right, {@code false} = left
     * @throws IOException on bus error
     */
    public void shiftCursor(boolean right) throws IOException {
        instr(CMD_SHIFT | (right ? 0x04 : 0));
    }

    /**
     * Shift the whole display one position (the cursor follows).
     *
     * @param right {@code true} = right, {@code false} = left
     * @throws IOException on bus error
     */
    public void shiftDisplay(boolean right) throws IOException {
        instr(CMD_SHIFT | 0x08 | (right ? 0x04 : 0));
    }

    /**
     * Return the cursor and a shifted display to the home position (2 ms).
     *
     * @throws IOException on bus error
     */
    public void returnHome() throws IOException {
        home();
    }

    /**
     * Set a raw DDRAM address (for use with display shift).
     *
     * @param address DDRAM address 0..0x7F
     * @throws IOException on bus error
     */
    public void setDdramAddress(int address) throws IOException {
        setDdram(address);
    }

    private void extBegin() throws IOException {
        instr(function(1));
    }

    private void extEnd() throws IOException {
        instr(function(0));
    }

    /**
     * Set the contrast C5..C0.
     *
     * @param value contrast 0..63
     * @throws IOException on bus error
     */
    public void setContrast(int value) throws IOException {
        contrast = value & 0x3F;
        extBegin();
        instr(powerByte());
        instr(CMD_CONTRAST | (contrast & 0x0F));
        extEnd();
    }

    /**
     * Switch the voltage booster on or off (needed at 3.3 V).
     *
     * @param on {@code true} = booster on
     * @throws IOException on bus error
     */
    public void setBooster(boolean on) throws IOException {
        bon = on ? 1 : 0;
        extBegin();
        instr(powerByte());
        extEnd();
    }

    /**
     * Set the voltage follower and the V0 amplification.
     *
     * @param on    {@code true} = follower on
     * @param ratio Rab2..Rab0 0..7: 1 + Rb/Ra = 1, 1.25, 1.5, 1.8, 2, 2.5, 3, 3.75
     * @throws IOException on bus error
     */
    public void setFollower(boolean on, int ratio) throws IOException {
        fon = on ? 1 : 0;
        rab = ratio & 7;
        extBegin();
        instr(CMD_FOLLOWER | (fon << 3) | rab);
        extEnd();
    }

    /**
     * Set the LCD bias: 1/5 (default) or 1/4. The oscillator frequency is kept.
     *
     * @param quarter {@code true} = 1/4 bias, {@code false} = 1/5 bias
     * @throws IOException on bus error
     */
    public void setBias(boolean quarter) throws IOException {
        bs = quarter ? 1 : 0;
        extBegin();
        instr(biasByte());
        extEnd();
    }

    /**
     * Set the internal oscillator frequency F2..F0; the bias is kept.
     *
     * @param value 0..7 (about 120 Hz at 0 to 347 Hz at 7 frame frequency, 4 = 183 Hz)
     * @throws IOException on bus error
     */
    public void setOscFrequency(int value) throws IOException {
        f = value & 7;
        extBegin();
        instr(biasByte());
        extEnd();
    }

    /**
     * Define a user character (CGRAM) and restore the DDRAM address.
     *
     * @param index character code 0..7
     * @param rows  8 row patterns, 5 bits each (bit 4 = leftmost pixel)
     * @throws IOException on bus error
     */
    public void createChar(int index, int[] rows) throws IOException {
        int saved = addr;
        instr(CMD_CGRAM | ((index & 7) << 3));
        for (int i = 0; i < 8; i++) data(rows[i] & 0x1F);
        setDdram(saved);
    }

    /**
     * Double-height font: one line of {@code columns} characters, only row 0 addressable. On
     * switches to 1-line mode ({@code N = 0}, {@code DH = 1}); off restores {@code N} for the
     * line count and {@code DH = 0}. The cursor goes to (0, 0); DDRAM is not cleared.
     *
     * @param on double height on
     * @throws IOException on bus error
     */
    public void setDoubleHeight(boolean on) throws IOException {
        if (on) {
            n = 0;
            dh = 1;
        } else {
            n = physN;
            dh = 0;
        }
        instr(function(0));
        setDdram(0);
    }

    /**
     * Turn the ICON display on or off (the reference module has no icons).
     *
     * @param on {@code true} = ICON display on
     * @throws IOException on bus error
     */
    public void icon(boolean on) throws IOException {
        ion = on ? 1 : 0;
        extBegin();
        instr(powerByte());
        extEnd();
    }

    /**
     * Write one ICON RAM byte.
     *
     * @param address ICON RAM address 0..15
     * @param value   byte to store
     * @throws IOException on bus error
     */
    public void writeIcon(int address, int value) throws IOException {
        int saved = addr;
        extBegin();
        instr(CMD_ICONADDR | (address & 0x0F));
        data(value);
        extEnd();
        setDdram(saved);
    }

    /**
     * Send any instruction byte; waits 2 ms for {@code 0x01..0x03}, else 30 us.
     *
     * @param instruction instruction byte
     * @throws IOException on bus error
     */
    public void sendCommand(int instruction) throws IOException {
        int b = instruction & 0xFF;
        instr(b, b >= 1 && b <= 3 ? 2000 : 30);
    }

    /**
     * Send any data byte and wait 30 us.
     *
     * @param value data byte
     * @throws IOException on bus error
     */
    public void sendData(int value) throws IOException {
        writeChar(value);
    }
}
