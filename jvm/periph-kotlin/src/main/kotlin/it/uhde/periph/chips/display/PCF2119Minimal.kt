package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * PCF2119x / PCF2113x — character LCD controller/driver with icons (minimal driver).
 *
 * Drives a 2 x 16 (PCF2119x) or 2 x 12 (PCF2113x) character LCD. The chip is the successor of
 * the PCF2116 (HD44780-style instructions, control-byte framing) with an extended instruction
 * table (H = 1) for icons, software-set LCD voltage, temperature compensation and display
 * mirroring. Every I2C transaction starts with a control byte (Co RS 000000); the driver uses
 * the plain [Connection] `write` call with Co = 0: `0x00` followed by an instruction byte, or
 * `0x40` followed by data bytes. It never reads the busy flag; every instruction is followed by
 * a fixed wait (40 us, 2 ms after Clear / Return Home). The I2C address is 0x3A (SA0 = VSS) or
 * 0x3B (SA0 = VDD); 400 kHz at most.
 *
 * The PCF2119 needs an external reset on its POR pin, which the driver does not drive. The
 * constructor runs the initialisation by instruction (works with and without it), zeroes the
 * CGRAM (it also holds the icons), clears the display and switches it on.
 *
 * LCD voltage: with `vlcd = 0.0` the internal voltage generator stays OFF, which is right for
 * modules with an external VLCD supply (switching the generator on against an external supply
 * damages the chip). A module without an external supply shows nothing until `vlcd` (volts,
 * 2.2 .. 6.5) is given.
 *
 * @param connection I2C connection bound to the PCF2119 address (400 kHz maximum)
 * @param variant 2119 or 2113
 * @param charset character ROM of the type number: A, D, F, I, R, S (PCF2119) or A, D, E, W (PCF2113)
 * @param vlcd internal LCD voltage in volts (2.2 .. 6.5), or 0 to leave the generator off
 * @throws IllegalArgumentException unknown variant, character set not available for the variant,
 *   or vlcd out of range
 */
open class PCF2119Minimal(
    protected val connection: Connection,
    variant: Int = 2119,
    charset: String = "A",
    vlcd: Double = 0.0
) {

    companion object {
        const val ADDR_SA0_LOW  = 0x3A
        const val ADDR_SA0_HIGH = 0x3B

        /** Lines of the default 2-line layout. */
        const val ROWS = 2

        /** 2 lines (default). */
        const val LAYOUT_2_LINES = 0
        /** 1 line of twice the columns. */
        const val LAYOUT_1_LINE = 1
        /** 1 line, MUX 1:9 (only line 1 is shown). */
        const val LAYOUT_1_LINE_MUX9 = 2

        const val CTRL_INSTR = 0x00
        const val CTRL_DATA  = 0x40

        const val CMD_CLEAR    = 0x01
        const val CMD_HOME     = 0x02
        const val CMD_ENTRY    = 0x04
        const val CMD_DISPLAY  = 0x08
        const val CMD_SHIFT    = 0x10
        const val CMD_FUNCTION = 0x20
        const val CMD_CGRAM    = 0x40
        const val CMD_DDRAM    = 0x80

        internal val TC_CODE = intArrayOf(0, 2, 1, 3)

        private const val CHUNK = 96 // data bytes per transaction

        /** @return the VLCD register code of [volts] (2.2 .. 6.5 V) */
        internal fun vlcdCode(volts: Double): Int {
            require(volts in 2.2..6.5) { "vlcd must be 2.2 .. 6.5 V" }
            return minOf(58, Math.round((volts - 1.82) / 0.08).toInt())
        }

        private fun sleepUs(us: Long) {
            try {
                if (us >= 1000) Thread.sleep(us / 1000) else Thread.sleep(0, (us * 1000).toInt())
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    protected val charset: Char
    protected val offset: Int
    protected val fullcols: Int
    protected val nicons: Int
    protected val iaddr: Int
    protected var layout: Int = LAYOUT_2_LINES
    protected var columnCount: Int = 0
    protected var rowCount: Int = 0
    protected var va: Int = 0
    protected var vb: Int = 0
    protected var stages: Int = 4
    protected var tc: Int = 0
    protected var screen: Int = 0
    protected var dispCfg: Int = 0
    protected var iconCtl: Int = 0
    protected var display: Int = 0x0C
    protected var entry: Int = 0x06
    protected var ddram: Int = 0
    protected val icons = IntArray(32)
    protected val iblink = IntArray(32)

    init {
        require(variant == 2119 || variant == 2113) { "variant must be 2119 or 2113" }
        val cs = charset.uppercase()
        val allowed = if (variant == 2119) "ADFIRS" else "ADEW"
        require(cs.length == 1 && allowed.contains(cs)) { "charset not available for this variant" }
        this.charset = cs[0]
        offset = if ("EFRS".contains(cs)) 0x80 else 0
        fullcols = if (variant == 2119) 16 else 12
        nicons = if (variant == 2119) 160 else 120
        iaddr = nicons / 5
        va = if (vlcd == 0.0) 0 else vlcdCode(vlcd)
        applyLayout()
        initSequence()
    }

    /** Number of display rows of the current layout. */
    val rows: Int get() = rowCount

    /** Number of characters per line of the current layout. */
    val columns: Int get() = columnCount

    /** Derive rows and columns from the layout without touching the bus. */
    protected fun applyLayout() {
        when (layout) {
            LAYOUT_1_LINE -> { columnCount = 2 * fullcols; rowCount = 1 }
            LAYOUT_1_LINE_MUX9 -> { columnCount = fullcols; rowCount = 1 }
            else -> { columnCount = fullcols; rowCount = 2 }
        }
    }

    /** @return the Function set instruction byte for instruction table [h] (0 or 1) */
    protected fun functionByte(h: Int): Int {
        val m = if (layout == LAYOUT_1_LINE) 0 else 1
        val sl = if (layout == LAYOUT_1_LINE_MUX9) 1 else 0
        return CMD_FUNCTION or 0x10 or (m shl 2) or (sl shl 1) or h
    }

    /** Send one instruction byte (control byte 0x00) and wait [waitUs] microseconds. */
    protected fun instr(b: Int, waitUs: Long) {
        connection.write(byteArrayOf(CTRL_INSTR.toByte(), b.toByte()))
        sleepUs(waitUs)
    }

    /** Send data bytes (control byte 0x40), one transaction per 96 bytes. */
    protected fun data(codes: ByteArray, off: Int = 0, len: Int = codes.size) {
        var o = off
        var left = len
        while (left > 0) {
            val count = minOf(left, CHUNK)
            val buf = ByteArray(1 + count)
            buf[0] = CTRL_DATA.toByte()
            System.arraycopy(codes, o, buf, 1, count)
            connection.write(buf)
            sleepUs(40)
            o += count
            left -= count
        }
    }

    /** Initialisation by instruction, extended-table values, CGRAM zeroing, clear, entry mode, display on. */
    protected fun initSequence() {
        sleepUs(2000)
        instr(0x30, 2000)
        instr(0x30, 2000)
        instr(0x30, 40)
        instr(functionByte(1), 40)
        instr(0x02 or screen, 40)
        instr(0x04 or dispCfg, 40)
        instr(0x08 or iconCtl, 40)
        instr(0x10 or TC_CODE[tc], 40)
        instr(0x40 or (stages - 2), 40)
        instr(0x80 or va, 40)
        instr(0xC0 or vb, 40)
        instr(functionByte(0), 40)
        instr(CMD_DISPLAY, 40)
        instr(CMD_DDRAM, 40)
        instr(CMD_CGRAM, 40)
        data(ByteArray(128))
        entry = 0x06
        clearDisplay()
        instr(entry, 40)
        display = 0x0C
        instr(display, 40)
    }

    /** Clear display, or the blank-0xA0 fill for character set R. */
    protected fun clearDisplay() {
        if (charset == 'R') {
            // Clear display would leave the 0x20 glyph; fill the DDRAM with the blank 0xA0.
            val blanks = ByteArray(80) { 0xA0.toByte() }
            instr(0x06, 40)
            instr(CMD_DDRAM, 40)
            data(blanks)
            instr(CMD_HOME, 2000)
            entry = 0x06 or (entry and 1)
            instr(entry, 40)
        } else {
            instr(CMD_CLEAR, 2000)
        }
        ddram = 0
    }

    /** Track the DDRAM address after [n] written characters. */
    protected fun advance(n: Int) {
        ddram = (if ((entry and 2) != 0) ddram + n else ddram - n) and 0x7F
    }

    /** Clear the display (2 ms); the cursor goes to the top left. Set R uses the blank 0xA0 fill. */
    fun clear() = clearDisplay()

    /** Return the cursor (and a shifted display) to the home position (waits 2 ms). */
    fun home() {
        instr(CMD_HOME, 2000)
        ddram = 0
    }

    /**
     * Move the cursor to ([col], [row]). Out-of-range positions are ignored.
     *
     * @param col column, 0 .. columns - 1
     * @param row row, 0 .. rows - 1
     */
    fun setCursor(col: Int, row: Int) {
        if (col < 0 || row < 0 || col >= columnCount || row >= rowCount) return
        ddram = (if (row == 0) 0x00 else 0x40) + col
        instr(CMD_DDRAM or ddram, 40)
    }

    /**
     * Write text at the cursor in one data transaction per 96 characters. ASCII 0x20 .. 0x7E is
     * written as is (offset by 0x80 for the character sets E, F, R and S, whose ROM holds ASCII at
     * 0xA0 .. 0xFF); any other character becomes `?`. The cursor does not wrap to the next line.
     *
     * @param text text to write
     */
    fun write(text: String) {
        val codes = ByteArray(text.length) {
            val c = text[it]
            ((if (c.code in 0x20..0x7E) c.code else '?'.code) or offset).toByte()
        }
        data(codes)
        advance(codes.size)
    }

    /**
     * Write one raw character code (including the CGRAM codes 0..15) at the cursor.
     *
     * @param code character code 0..255
     */
    fun writeChar(code: Int) {
        data(byteArrayOf(code.toByte()))
        advance(1)
    }

    /**
     * Move the cursor to ([col], [row]) and write [text].
     *
     * @param col column
     * @param row row
     * @param text text to write
     */
    fun printAt(col: Int, row: Int, text: String) {
        setCursor(col, row)
        write(text)
    }
}
