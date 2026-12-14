package it.uhde.periph.chips.display

import it.uhde.periph.connection.CharLcdConnection

/**
 * HD44780 — character LCD driver (full driver): the 5 x 10 font, display / cursor / blink
 * control, backlight, entry mode, shifts, raw DDRAM addressing, user characters (CGRAM) and
 * raw instruction / data access.
 *
 * @param connection link to the controller
 * @param columns characters per row
 * @param rows 1, 2 or 4 (`columns * rows <= 80`)
 * @param rom character ROM variant, "A00" or "A02"
 * @param tallFont 5 x 10 font; only used with one row
 */
class Hd44780Full(
    connection: CharLcdConnection,
    columns: Int = 16,
    rows: Int = 2,
    rom: String = "A00",
    tallFont: Boolean = false,
) : Hd44780Minimal(connection, columns, rows, rom, tallFont) {

    /**
     * Turn the display on or off (the DDRAM content is kept).
     *
     * @param on display on
     */
    fun display(on: Boolean) {
        displayControl = if (on) displayControl or 0x04 else displayControl and 0x04.inv()
        command(displayControl)
    }

    /**
     * Show the underline cursor and/or the blinking block.
     *
     * @param on underline cursor
     * @param blink blinking block
     */
    fun cursor(on: Boolean, blink: Boolean = false) {
        displayControl = (displayControl and 0x0C) or (if (on) 0x02 else 0) or (if (blink) 0x01 else 0)
        command(displayControl)
    }

    /**
     * Switch the backlight; ignored where the link has none.
     *
     * @param on backlight on
     */
    fun backlight(on: Boolean) = connection.setBacklight(on)

    /**
     * Set the cursor direction and the display shift on write.
     *
     * @param increment the address counts up after each character
     * @param shift the display shifts on each write
     */
    fun setEntryMode(increment: Boolean, shift: Boolean) {
        this.increment = increment
        command(CMD_ENTRY or (if (increment) 0x02 else 0) or (if (shift) 0x01 else 0))
    }

    /**
     * Move the cursor one position without writing.
     *
     * @param right move right
     */
    fun shiftCursor(right: Boolean) {
        command(CMD_SHIFT or (if (right) 0x04 else 0))
        step(right)
    }

    /**
     * Shift every row of the display one position; DDRAM is unchanged.
     *
     * @param right shift right
     */
    fun shiftDisplay(right: Boolean) = command(CMD_SHIFT or 0x08 or (if (right) 0x04 else 0))

    /**
     * Set the raw DDRAM address, for text beyond the visible window.
     *
     * @param address 0x00..0x7F
     */
    fun setDdramAddress(address: Int) {
        this.address = address and 0x7F
        command(CMD_DDRAM or this.address)
    }

    /**
     * Define a user character in CGRAM and restore the DDRAM address. The character is shown
     * by code `index` (tall font: `index * 2`).
     *
     * @param index 0..7 (tall font: 0..3)
     * @param rows 8 row patterns of 5 bits, bit 4 = leftmost (tall font: 10)
     * @throws IllegalArgumentException for an index or row count out of range
     */
    fun createChar(index: Int, rows: IntArray) {
        val count = if (tall) 10 else 8
        require(index >= 0 && index < (if (tall) 4 else 8) && rows.size == count) {
            "invalid character index or row count"
        }
        val base = index * (if (tall) 16 else 8)
        // With a decrementing address counter the pattern is written from its last row.
        command(CMD_CGRAM or (if (increment) base else base + count - 1))
        for (i in 0 until count) data(rows[if (increment) i else count - 1 - i] and 0x1F)
        command(CMD_DDRAM or address)
    }

    /**
     * Send a raw instruction; waits 5 ms for 0x01..0x03, else 100 us. Bypasses the address
     * tracking: call [setCursor] afterwards.
     *
     * @param value instruction byte
     */
    fun sendCommand(value: Int) = command(value and 0xFF)

    /**
     * Send a raw data byte. Bypasses the address tracking.
     *
     * @param value data byte
     */
    fun sendData(value: Int) = data(value and 0xFF)
}
