package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.CharLcdConnection

/**
 * HD44780 — character LCD driver (full driver): the 5 x 10 font, display / cursor / blink
 * control, backlight, entry mode, shifts, raw DDRAM addressing, user characters (CGRAM) and
 * raw instruction / data access.
 */
@CompileStatic
class Hd44780Full extends Hd44780Minimal {

    /**
     * Construct the driver and initialise the display.
     *
     * @param connection link to the controller
     * @param columns    characters per row
     * @param rows       1, 2 or 4 ({@code columns * rows <= 80})
     * @param rom        character ROM variant, "A00" or "A02"
     * @param tallFont   5 x 10 font; only used with one row
     */
    Hd44780Full(CharLcdConnection connection, int columns = 16, int rows = 2, String rom = 'A00',
                boolean tallFont = false) {
        super(connection, columns, rows, rom, tallFont, true)
    }

    /**
     * Turn the display on or off (the DDRAM content is kept).
     *
     * @param on display on
     */
    void display(boolean on) {
        displayControl = on ? (displayControl | 0x04) : (displayControl & ~0x04)
        command(displayControl)
    }

    /**
     * Show the underline cursor and/or the blinking block.
     *
     * @param on    underline cursor
     * @param blink blinking block
     */
    void cursor(boolean on, boolean blink = false) {
        displayControl = (displayControl & 0x0C) | (on ? 0x02 : 0) | (blink ? 0x01 : 0)
        command(displayControl)
    }

    /**
     * Switch the backlight; ignored where the link has none.
     *
     * @param on backlight on
     */
    void backlight(boolean on) {
        connection.setBacklight(on)
    }

    /**
     * Set the cursor direction and the display shift on write.
     *
     * @param increment the address counts up after each character
     * @param shift     the display shifts on each write
     */
    void setEntryMode(boolean increment, boolean shift) {
        this.increment = increment
        command(CMD_ENTRY | (increment ? 0x02 : 0) | (shift ? 0x01 : 0))
    }

    /**
     * Move the cursor one position without writing.
     *
     * @param right move right
     */
    void shiftCursor(boolean right) {
        command(CMD_SHIFT | (right ? 0x04 : 0))
        step(right)
    }

    /**
     * Shift every row of the display one position; DDRAM is unchanged.
     *
     * @param right shift right
     */
    void shiftDisplay(boolean right) {
        command(CMD_SHIFT | 0x08 | (right ? 0x04 : 0))
    }

    /**
     * Set the raw DDRAM address, for text beyond the visible window.
     *
     * @param address 0x00..0x7F
     */
    void setDdramAddress(int address) {
        this.address = address & 0x7F
        command(CMD_DDRAM | this.address)
    }

    /**
     * Define a user character in CGRAM and restore the DDRAM address. The character is shown
     * by code {@code index} (tall font: {@code index * 2}).
     *
     * @param index 0..7 (tall font: 0..3)
     * @param rows  8 row patterns of 5 bits, bit 4 = leftmost (tall font: 10)
     * @throws IllegalArgumentException for an index or row count out of range
     */
    void createChar(int index, int[] rows) {
        int count = tallFont ? 10 : 8
        if (index < 0 || index >= (tallFont ? 4 : 8) || rows.length != count) {
            throw new IllegalArgumentException('invalid character index or row count')
        }
        int base = index * (tallFont ? 16 : 8)
        // With a decrementing address counter the pattern is written from its last row.
        command(CMD_CGRAM | (increment ? base : base + count - 1))
        for (int i = 0; i < count; i++) {
            data(rows[increment ? i : count - 1 - i] & 0x1F)
        }
        command(CMD_DDRAM | address)
    }

    /**
     * Send a raw instruction; waits 5 ms for 0x01..0x03, else 100 us. Bypasses the address
     * tracking: call {@link #setCursor} afterwards.
     *
     * @param value instruction byte
     */
    void sendCommand(int value) {
        command(value & 0xFF)
    }

    /**
     * Send a raw data byte. Bypasses the address tracking.
     *
     * @param value data byte
     */
    void sendData(int value) {
        data(value & 0xFF)
    }
}
