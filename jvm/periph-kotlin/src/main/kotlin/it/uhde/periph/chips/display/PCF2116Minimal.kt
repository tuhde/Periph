package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * PCF2116 — character LCD controller/driver (minimal driver).
 *
 * Drives a 2 x 24 character LCD (PCF2116x, MUX 1:32, G = 0: the LCD voltage is set by the
 * external V0 input) out of the box. The chip has an HD44780-style instruction set but no
 * register map: every I2C transaction starts with a control byte (Co RS R/W 0 0 0 0 0). The
 * driver uses the plain [Connection] `write` call with Co = 0: `0x00` followed by an
 * instruction byte, or `0x40` followed by data bytes. It never reads the busy flag; every
 * instruction is followed by a fixed wait (40 us, 2 ms after Clear / Return Home). The I2C
 * address is 0x3A (SA0 = VSS) or 0x3B (SA0 = VDD); the chip supports 100 kHz at most.
 *
 * The constructor waits for the internal power-up reset (2 ms), then sends Function set,
 * Display control (display on, cursor off), Clear display and Entry mode (increment, no shift).
 *
 * @param connection I2C connection bound to the PCF2116 address (100 kHz maximum)
 * @param layout one of the `LAYOUT_*` constants (default 2 x 24)
 * @param generator Function set G bit (on-chip VLCD generation)
 */
open class PCF2116Minimal(
    protected val connection: Connection,
    layout: Int = LAYOUT_2X24,
    generator: Boolean = false
) {

    companion object {
        const val ADDR_SA0_LOW  = 0x3A
        const val ADDR_SA0_HIGH = 0x3B

        /** Characters per line of the default 2 x 24 layout. */
        const val COLUMNS = 24
        /** Lines of the default 2 x 24 layout. */
        const val ROWS = 2

        /** 1 line x 24 characters, MUX 1:16 (PCF2116x). */
        const val LAYOUT_1X24 = 0
        /** 2 lines x 12 characters, MUX 1:16 (PCF2114x). */
        const val LAYOUT_2X12 = 1
        /** 2 lines x 24 characters, MUX 1:32 (default). */
        const val LAYOUT_2X24 = 2
        /** 4 lines x 12 characters, MUX 1:32. */
        const val LAYOUT_4X12 = 3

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

        private const val CHUNK = 96 // data bytes per transaction

        // layout -> N, M, columns
        private val LAYOUTS = arrayOf(intArrayOf(0, 0, 24), intArrayOf(0, 0, 12), intArrayOf(1, 0, 24), intArrayOf(1, 1, 12))
        // layout -> DDRAM line start addresses
        private val STARTS = arrayOf(
            intArrayOf(0x00), intArrayOf(0x00, 0x40), intArrayOf(0x00, 0x40), intArrayOf(0x00, 0x20, 0x40, 0x60)
        )

        private fun sleepUs(us: Long) {
            try {
                if (us >= 1000) Thread.sleep(us / 1000) else Thread.sleep(0, (us * 1000).toInt())
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    protected var n: Int = 0
    protected var m: Int = 0
    protected var g: Int = 0
    protected var columnCount: Int = 0
    protected var starts: IntArray = intArrayOf()
    protected var displayByte: Int = 0x0C
    protected var entryByte: Int = 0x06

    init {
        setLayout(layout, generator)
        initSequence()
    }

    /** Select the layout and the generator bit without touching the bus. */
    protected fun setLayout(layout: Int, generator: Boolean) {
        require(layout in LAYOUTS.indices) { "layout must be one of the LAYOUT_* constants" }
        n = LAYOUTS[layout][0]
        m = LAYOUTS[layout][1]
        columnCount = LAYOUTS[layout][2]
        starts = STARTS[layout]
        g = if (generator) 1 else 0
    }

    /** The Function set instruction byte. */
    protected fun functionByte(): Int = CMD_FUNCTION or (n shl 3) or (m shl 2) or (g shl 1)

    /** Send one instruction byte (control byte 0x00) and wait `waitUs` microseconds. */
    protected fun instr(b: Int, waitUs: Long = 40) {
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

    /** Wait for the power-up reset, then Function set, Display control, Clear, Entry mode. */
    protected fun initSequence() {
        sleepUs(2000)
        instr(functionByte())
        instr(displayByte)
        instr(CMD_CLEAR, 2000)
        instr(entryByte)
    }

    /** Clear the display (Clear display, 2 ms); the cursor goes to the top left. */
    fun clear() = instr(CMD_CLEAR, 2000)

    /** Return the cursor (and a shifted display) to the home position (waits 2 ms). */
    fun home() = instr(CMD_HOME, 2000)

    /**
     * Move the cursor to (`col`, `row`). Out-of-range positions are ignored.
     *
     * @param col column, 0 .. columns - 1
     * @param row row, 0 .. lines - 1
     */
    fun setCursor(col: Int, row: Int) {
        if (col < 0 || row < 0 || col >= columnCount || row >= starts.size) return
        instr(CMD_DDRAM or (starts[row] + col))
    }

    /**
     * Write text at the cursor in one data transaction per 96 characters. ASCII 0x20 .. 0x7E is
     * written as is; any other character becomes `?`. The cursor does not wrap to the next line
     * (the DDRAM lines are not consecutive).
     *
     * @param text text to write
     */
    fun write(text: String) {
        val codes = ByteArray(text.length) { i ->
            val c = text[i]
            (if (c.code in 0x20..0x7E) c.code else '?'.code).toByte()
        }
        data(codes)
    }

    /**
     * Write one raw character code (including the CGRAM codes 0..15) at the cursor.
     *
     * @param code character code 0..255
     */
    fun writeChar(code: Int) = data(byteArrayOf(code.toByte()))

    /**
     * Move the cursor to (`col`, `row`) and write `text`.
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
