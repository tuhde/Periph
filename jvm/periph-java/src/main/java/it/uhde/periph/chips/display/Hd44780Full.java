package it.uhde.periph.chips.display;

import it.uhde.periph.connection.CharLcdConnection;

import java.io.IOException;

/**
 * HD44780 — character LCD driver (full driver): the 5 x 10 font, display / cursor / blink
 * control, backlight, entry mode, shifts, raw DDRAM addressing, user characters (CGRAM) and
 * raw instruction / data access.
 */
public class Hd44780Full extends Hd44780Minimal {

    /**
     * Construct a 16 x 2 driver with the A00 ROM and initialise the display.
     *
     * @param connection link to the controller
     * @throws IOException on bus error
     */
    public Hd44780Full(CharLcdConnection connection) throws IOException {
        this(connection, 16, 2, ROM_A00, false);
    }

    /**
     * Construct the driver and initialise the display.
     *
     * @param connection link to the controller
     * @param columns    characters per row
     * @param rows       1, 2 or 4 ({@code columns * rows <= 80})
     * @param rom        {@link #ROM_A00} or {@link #ROM_A02}
     * @throws IOException on bus error
     */
    public Hd44780Full(CharLcdConnection connection, int columns, int rows, String rom) throws IOException {
        this(connection, columns, rows, rom, false);
    }

    /**
     * Construct the driver and initialise the display.
     *
     * @param connection link to the controller
     * @param columns    characters per row
     * @param rows       1, 2 or 4 ({@code columns * rows <= 80})
     * @param rom        {@link #ROM_A00} or {@link #ROM_A02}
     * @param tallFont   5 x 10 font; only used with {@code rows == 1}
     * @throws IOException on bus error
     */
    public Hd44780Full(CharLcdConnection connection, int columns, int rows, String rom, boolean tallFont)
            throws IOException {
        super(connection, columns, rows, rom, tallFont);
    }

    /**
     * Turn the display on or off (the DDRAM content is kept).
     *
     * @param on display on
     * @throws IOException on bus error
     */
    public void display(boolean on) throws IOException {
        display = on ? display | 0x04 : display & ~0x04;
        command(display);
    }

    /**
     * Show the underline cursor and/or the blinking block.
     *
     * @param on    underline cursor
     * @param blink blinking block
     * @throws IOException on bus error
     */
    public void cursor(boolean on, boolean blink) throws IOException {
        display = (display & 0x0C) | (on ? 0x02 : 0) | (blink ? 0x01 : 0);
        command(display);
    }

    /**
     * Switch the backlight; ignored where the link has none.
     *
     * @param on backlight on
     * @throws IOException on bus error
     */
    public void backlight(boolean on) throws IOException {
        connection.setBacklight(on);
    }

    /**
     * Set the cursor direction and the display shift on write.
     *
     * @param increment the address counts up after each character
     * @param shift     the display shifts on each write
     * @throws IOException on bus error
     */
    public void setEntryMode(boolean increment, boolean shift) throws IOException {
        this.increment = increment;
        command(CMD_ENTRY | (increment ? 0x02 : 0) | (shift ? 0x01 : 0));
    }

    /**
     * Move the cursor one position without writing.
     *
     * @param right {@code true} moves right
     * @throws IOException on bus error
     */
    public void shiftCursor(boolean right) throws IOException {
        command(CMD_SHIFT | (right ? 0x04 : 0));
        step(right);
    }

    /**
     * Shift every row of the display one position; DDRAM is unchanged.
     *
     * @param right {@code true} shifts right
     * @throws IOException on bus error
     */
    public void shiftDisplay(boolean right) throws IOException {
        command(CMD_SHIFT | 0x08 | (right ? 0x04 : 0));
    }

    /**
     * Set the raw DDRAM address, for text beyond the visible window.
     *
     * @param address 0x00..0x7F
     * @throws IOException on bus error
     */
    public void setDdramAddress(int address) throws IOException {
        this.address = address & 0x7F;
        command(CMD_DDRAM | this.address);
    }

    /**
     * Define a user character in CGRAM and restore the DDRAM address. The character is shown
     * by code {@code index} (tall font: {@code index * 2}).
     *
     * @param index 0..7 (tall font: 0..3)
     * @param rows  8 row patterns of 5 bits, bit 4 = leftmost (tall font: 10)
     * @throws IllegalArgumentException for an index or row count out of range
     * @throws IOException              on bus error
     */
    public void createChar(int index, int[] rows) throws IOException {
        int count = tallFont ? 10 : 8;
        if (index < 0 || index >= (tallFont ? 4 : 8) || rows.length != count) {
            throw new IllegalArgumentException("invalid character index or row count");
        }
        int base = index * (tallFont ? 16 : 8);
        // With a decrementing address counter the pattern is written from its last row.
        command(CMD_CGRAM | (increment ? base : base + count - 1));
        for (int i = 0; i < count; i++) data(rows[increment ? i : count - 1 - i] & 0x1F);
        command(CMD_DDRAM | address);
    }

    /**
     * Send a raw instruction; waits 5 ms for 0x01..0x03, else 100 us. Bypasses the address
     * tracking: call {@link #setCursor} afterwards.
     *
     * @param value instruction byte
     * @throws IOException on bus error
     */
    public void sendCommand(int value) throws IOException {
        command(value & 0xFF);
    }

    /**
     * Send a raw data byte. Bypasses the address tracking.
     *
     * @param value data byte
     * @throws IOException on bus error
     */
    public void sendData(int value) throws IOException {
        data(value & 0xFF);
    }
}
