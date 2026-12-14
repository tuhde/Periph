package it.uhde.periph.chips.display

import it.uhde.periph.connection.CharLcdConnection

/**
 * HD44780 (SPLC780D, AiP31068, RW1063) — character LCD driver (minimal driver).
 *
 * Prints text on a 16 x 2 (or 20 x 4) module through any [CharLcdConnection]: a PCF8574
 * backpack, a 4-bit parallel bus or a native I2C controller. The driver is write-only; every
 * instruction is followed by a fixed wait. Contrast is set by the module's V0 potentiometer,
 * not by software: a blank or solid-block display is almost always contrast.
 *
 * The constructor runs the initialisation sequence: interface reset, backlight on, function
 * set, display off, clear, entry mode (increment, no shift), display on.
 *
 * @param connection link to the controller
 * @param columns characters per row
 * @param rows 1, 2 or 4 (`columns * rows <= 80`)
 * @param rom character ROM variant, "A00" or "A02"
 * @param tallFont 5 x 10 font (used by [Hd44780Full]); only with one row
 * @throws IllegalArgumentException for an unsupported geometry or ROM
 */
open class Hd44780Minimal protected constructor(
    protected val connection: CharLcdConnection,
    protected val columns: Int,
    protected val rows: Int,
    rom: String,
    tallFont: Boolean,
) {
    /**
     * Construct the driver and initialise the display.
     *
     * @param connection link to the controller
     * @param columns characters per row
     * @param rows 1, 2 or 4 (`columns * rows <= 80`)
     * @param rom character ROM variant, "A00" or "A02"
     */
    constructor(connection: CharLcdConnection, columns: Int = 16, rows: Int = 2, rom: String = "A00") :
        this(connection, columns, rows, rom, false)

    private val a02 = rom == "A02"

    /** Whether the 5 x 10 font is in use. */
    protected val tall = tallFont && rows == 1

    /** Display ON/OFF byte: D, C, B. */
    protected var displayControl = 0x0C

    /** Tracked DDRAM address counter. */
    protected var address = 0

    /** Entry mode I/D. */
    protected var increment = true

    init {
        require((rows == 1 || rows == 2 || rows == 4) && columns >= 1 && columns * rows <= 80) {
            "unsupported geometry ${columns}x$rows"
        }
        require(rom == "A00" || rom == "A02") { "rom must be A00 or A02" }
        connection.resetInterface()
        connection.setBacklight(true)
        var function = CMD_FUNCTION
        if (connection.interfaceBits() == 8) function = function or 0x10
        if (rows > 1) function = function or 0x08
        if (tall) function = function or 0x04
        command(function)
        command(CMD_DISPLAY)
        connection.write(CMD_CLEAR, false)
        connection.delayMs(10)
        command(CMD_ENTRY or 0x02)
        command(displayControl)
    }

    private fun code(c: Int): Int {
        if (c <= 0x0F) return c
        if (a02) {
            if (c in 0x20..0x7E || c in 0xA1..0xA7 || c in 0xA9..0xAB || c == 0xAE || c in 0xB0..0xB3 ||
                c in 0xB5..0xB7 || c in 0xB9..0xFF
            ) return c
            return A02[c] ?: '?'.code
        }
        if (c in 0x20..0x7D && c != '\\'.code) return c
        if (c in 0xFF61..0xFF9F) return c - 0xFEC0
        return A00[c] ?: '?'.code
    }

    /** Send one instruction and wait 100 us (5 ms for Clear / Return Home). */
    protected fun command(value: Int) {
        connection.write(value, false)
        if (value <= 0x03) connection.delayMs(5) else connection.delayUs(100)
    }

    /** Send one data byte and wait 100 us. */
    protected fun data(value: Int) {
        connection.write(value, true)
        connection.delayUs(100)
    }

    /** Move the tracked address counter one cell, wrapping as the controller does. */
    protected fun step(forward: Boolean) {
        var next = if (forward) address + 1 else address - 1
        if (rows > 1) {
            if (next == 0x28) next = 0x40
            else if (next == 0x68 || next < 0) next = if (forward) 0x00 else 0x67
            else if (next == 0x3F) next = 0x27
        } else if (next >= 0x50) {
            next = 0x00
        } else if (next < 0) {
            next = 0x4F
        }
        address = next
    }

    /**
     * Fill the display with spaces, set address 0, undo a display shift and set the entry
     * direction to increment.
     */
    fun clear() {
        command(CMD_CLEAR)
        address = 0
        increment = true
    }

    /** Return the cursor to address 0 and undo a display shift; DDRAM is kept. */
    fun home() {
        command(CMD_HOME)
        address = 0
    }

    /**
     * Move the cursor. Out-of-range positions are ignored.
     *
     * @param col column, 0-based
     * @param row row, 0-based
     */
    fun setCursor(col: Int, row: Int) {
        if (col !in 0 until columns || row !in 0 until rows) return
        address = (row and 1) * 0x40 + (if (row >= 2) columns else 0) + col
        command(CMD_DDRAM or address)
    }

    /**
     * Write text at the cursor, one cell per code point, mapped to the ROM variant. Code points
     * 0x00..0x0F pass through (CGRAM characters; newline and tab are not interpreted);
     * characters the ROM does not have become '?'.
     *
     * @param text text to write
     */
    fun write(text: String) {
        for (c in text.codePoints().toArray()) writeChar(code(c))
    }

    /**
     * Write one raw character code at the cursor.
     *
     * @param code 0x00..0xFF
     */
    fun writeChar(code: Int) {
        data(code and 0xFF)
        step(increment)
    }

    /**
     * Move the cursor and write text.
     *
     * @param col column, 0-based
     * @param row row, 0-based
     * @param text text to write
     */
    fun printAt(col: Int, row: Int, text: String) {
        setCursor(col, row)
        write(text)
    }

    companion object {
        const val CMD_CLEAR = 0x01
        const val CMD_HOME = 0x02
        const val CMD_ENTRY = 0x04
        const val CMD_DISPLAY = 0x08
        const val CMD_SHIFT = 0x10
        const val CMD_FUNCTION = 0x20
        const val CMD_CGRAM = 0x40
        const val CMD_DDRAM = 0x80

        private val A00: Map<Int, Int> = "¥→←°αäβßεµμσρ√¢ñöθ∞ΩüΣπ÷█".map { it.code }.zip(
            listOf(
                0x5C, 0x7E, 0x7F, 0xDF, 0xE0, 0xE1, 0xE2, 0xE2, 0xE3, 0xE4, 0xE4, 0xE5, 0xE6, 0xE8, 0xEC, 0xEE,
                0xEF, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6, 0xF7, 0xFD, 0xFF,
            ),
        ).toMap()
        private val A02: Map<Int, Int> = "⌂↑↓→←≤≥απΣστΘΩδ∞♥εƒωμ".map { it.code }.zip(
            listOf(
                0x7F, 0x18, 0x19, 0x1A, 0x1B, 0x1C, 0x1D, 0x90, 0x93, 0x94, 0x95, 0x97, 0x99, 0x9A, 0x9B, 0x9C,
                0x9D, 0x9E, 0xA8, 0xB8, 0xB5,
            ),
        ).toMap()
    }
}
