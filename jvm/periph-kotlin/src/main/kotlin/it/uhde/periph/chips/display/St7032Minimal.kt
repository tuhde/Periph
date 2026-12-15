package it.uhde.periph.chips.display

import it.uhde.periph.connection.CharLcdConnection

/**
 * ST7032 character LCD controller (I2C, 3.3 V) — minimal driver.
 *
 * Prints text on a 2 x 16 module such as the Newhaven NHD-C0216CiZ through an
 * `I2CCharLcdConnection` (`specs/transport_charlcd.md`). The HD44780-compatible instruction set
 * has an extension table (Function Set `IS = 1`) for bias / oscillator, booster, follower and
 * contrast; the 3.3 V preset is sent at initialisation. The driver is write-only: every
 * instruction and data byte is followed by a fixed wait (30 us, 2 ms after Clear / Return Home).
 *
 * The constructor runs the initialisation sequence: interface reset (50 ms), Function Set
 * `0x39`, Bias `0x14`, Contrast `0x78`, Power `0x56` (booster on), Follower `0x6C`, 200 ms,
 * Function Set `0x38`, Display on `0x0C`, Clear, Entry Mode `0x06`.
 *
 * @param connection link to the controller (I2C address `0x3E`)
 * @param lines 1 or 2
 * @param columns 8 or 16
 * @param supply 0 = 3.3 V (booster on), 1 = 5 V (booster off)
 * @param contrast contrast C5..C0 0..63, or -1 for the preset of the supply
 * @throws IllegalArgumentException for unsupported lines, columns or supply
 */
open class St7032Minimal protected constructor(
    protected val connection: CharLcdConnection,
    protected val lines: Int,
    protected val columns: Int,
    supply: Int,
    contrast: Int,
) {
    /**
     * Construct a 2 x 16 driver for 3.3 V and initialise the display.
     *
     * @param connection link to the controller
     */
    constructor(connection: CharLcdConnection) : this(connection, 2, 16, 0, -1)

    /** N of the module's line count. */
    protected val physN = if (lines == 2) 1 else 0

    /** Function Set N. */
    protected var n = physN

    /** Function Set DH. */
    protected var dh = 0

    /** Booster on. */
    protected var bon = if (supply == 0) 1 else 0

    /** ICON display on. */
    protected var ion = 0

    /** Contrast C5..C0. */
    protected var contrastBits = if (contrast >= 0) contrast and 0x3F else if (supply == 0) 40 else 9

    /** Follower on. */
    protected var fon = 1

    /** Rab2..0. */
    protected var rab = 4

    /** Bias 1/4. */
    protected var bs = 0

    /** Oscillator F2..F0. */
    protected var f = 4

    /** Display ON/OFF byte. */
    protected var displayControl = 0x0C

    /** Entry Mode byte. */
    protected var entry = 0x06

    /** Cached DDRAM address. */
    protected var addr = 0

    init {
        require(lines == 1 || lines == 2) { "lines must be 1 or 2" }
        require(columns == 8 || columns == 16) { "columns must be 8 or 16" }
        require(supply == 0 || supply == 1) { "supply must be 0 (3.3 V) or 1 (5 V)" }
        connection.resetInterface()
        instr(function(1))
        instr(biasByte())
        instr(CMD_CONTRAST or (contrastBits and 0x0F))
        instr(powerByte())
        instr(CMD_FOLLOWER or (fon shl 3) or rab)
        connection.delayMs(200) // booster / V0 settle
        instr(function(0))
        instr(displayControl)
        instr(CMD_CLEAR, 2000)
        instr(entry)
        addr = 0
    }

    /** Characters per line. */
    fun columns(): Int = columns

    /** Number of lines. */
    fun rows(): Int = lines

    /** Send one instruction byte and wait [waitUs] microseconds. */
    protected fun instr(value: Int, waitUs: Int = 30) {
        connection.write(value and 0xFF, false)
        if (waitUs >= 1000) connection.delayMs((waitUs + 999) / 1000) else connection.delayUs(waitUs)
    }

    /** Send one data byte and wait 30 us. */
    protected fun data(value: Int) {
        connection.write(value and 0xFF, true)
        connection.delayUs(30)
    }

    /** Set the DDRAM address. */
    protected fun setDdram(address: Int) {
        addr = address and 0x7F
        instr(CMD_DDRAM or addr)
    }

    /** Function Set byte (DL = 1) for the cached N / DH and instruction table 0 or 1. */
    protected fun function(table: Int): Int = CMD_FUNCTION or 0x10 or (n shl 3) or (dh shl 2) or (table and 1)

    /** Power/ICON/Contrast high byte from the cached Ion, Bon and contrast. */
    protected fun powerByte(): Int = CMD_POWER or (ion shl 3) or (bon shl 2) or ((contrastBits shr 4) and 3)

    /** Bias / oscillator byte. */
    protected fun biasByte(): Int = CMD_BIAS or (bs shl 3) or f

    /** Clear the display (Clear Display, 2 ms); the cursor goes to the top left. */
    fun clear() {
        instr(CMD_CLEAR, 2000)
        addr = 0
    }

    /** Return the cursor (and a shifted display) to the home position (Return Home, 2 ms). */
    fun home() {
        instr(CMD_HOME, 2000)
        addr = 0
    }

    /**
     * Move the cursor. Out-of-range positions are ignored.
     *
     * @param col column, 0 .. columns - 1
     * @param row row, 0 .. rows - 1
     */
    fun setCursor(col: Int, row: Int) {
        val visible = if (dh == 1) 1 else lines
        if (col < 0 || row < 0 || col >= columns || row >= visible) return
        setDdram(row * 0x40 + col)
    }

    /**
     * Write text at the cursor, one data byte per character with a 30 us gap. ASCII
     * `0x20 .. 0x7D` is written as is; any other character becomes `?`. The cursor does not wrap
     * to the next line.
     *
     * @param text the text
     */
    fun write(text: String) {
        text.codePoints().forEach { c -> writeChar(if (c in 0x20..0x7D) c else '?'.code) }
    }

    /**
     * Write one raw character code (including the CGRAM codes 0..7) at the cursor.
     *
     * @param code character code 0..255
     */
    fun writeChar(code: Int) {
        data(code)
        addr = (addr + 1) and 0x7F
    }

    /**
     * Move the cursor to (col, row) and write text.
     *
     * @param col column
     * @param row row
     * @param text the text
     */
    fun printAt(col: Int, row: Int, text: String) {
        setCursor(col, row)
        write(text)
    }

    companion object {
        /** Characters per line of the reference module. */
        const val COLUMNS = 16

        /** Lines of the reference module. */
        const val ROWS = 2

        protected const val CMD_CLEAR = 0x01
        protected const val CMD_HOME = 0x02
        protected const val CMD_ENTRY = 0x04
        protected const val CMD_DISPLAY = 0x08
        protected const val CMD_SHIFT = 0x10
        protected const val CMD_FUNCTION = 0x20
        protected const val CMD_CGRAM = 0x40
        protected const val CMD_DDRAM = 0x80
        protected const val CMD_BIAS = 0x10
        protected const val CMD_ICONADDR = 0x40
        protected const val CMD_POWER = 0x50
        protected const val CMD_FOLLOWER = 0x60
        protected const val CMD_CONTRAST = 0x70
    }
}
