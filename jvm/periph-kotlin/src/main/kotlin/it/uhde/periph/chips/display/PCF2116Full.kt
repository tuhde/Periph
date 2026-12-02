package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * PCF2116 — character LCD controller/driver (full driver).
 *
 * Extends [PCF2116Minimal] with the four layouts of the PCF2116x / PCF2114x family, the voltage
 * generator bit, display control (on/off, cursor, blink, entry mode, shifts), 16 user characters
 * (CGRAM), raw character writes, the initialisation-by-instruction sequence and the optional
 * busy-flag read-back.
 *
 * @param connection I2C connection bound to the PCF2116 address (100 kHz maximum)
 * @param layout [LAYOUT_1X24], [LAYOUT_2X12], [LAYOUT_2X24] (default) or [LAYOUT_4X12]
 * @param generator Function set G bit (VLCD = V0 - 0.8 VDD)
 */
class PCF2116Full(connection: Connection, layout: Int = PCF2116Minimal.LAYOUT_2X24, generator: Boolean = false) :
    PCF2116Minimal(connection, layout, generator) {

    companion object {
        /** 1 line x 24 characters, MUX 1:16 (PCF2116x). */
        const val LAYOUT_1X24 = PCF2116Minimal.LAYOUT_1X24
        /** 2 lines x 12 characters, MUX 1:16 (PCF2114x). */
        const val LAYOUT_2X12 = PCF2116Minimal.LAYOUT_2X12
        /** 2 lines x 24 characters, MUX 1:32 (default). */
        const val LAYOUT_2X24 = PCF2116Minimal.LAYOUT_2X24
        /** 4 lines x 12 characters, MUX 1:32. */
        const val LAYOUT_4X12 = PCF2116Minimal.LAYOUT_4X12
    }

    /** Busy flag and address counter returned by [readBusy]. */
    data class BusyStatus(val busy: Boolean, val address: Int)

    private val cgram = ByteArray(128) // shadow of the 16 user characters

    /**
     * Select the display layout and the voltage generator (Function set).
     *
     * @param layout [LAYOUT_1X24], [LAYOUT_2X12], [LAYOUT_2X24] or [LAYOUT_4X12]
     * @param generator `true` = G bit set (VLCD = V0 - 0.8 VDD), `false` = VLCD = V0
     * @throws IllegalArgumentException if the layout is invalid (nothing is sent)
     */
    fun configure(layout: Int, generator: Boolean = false) {
        setLayout(layout, generator)
        instr(functionByte())
    }

    /** The number of display lines of the current layout. */
    fun lines(): Int = starts.size

    /** The number of characters per line of the current layout. */
    fun columns(): Int = columnCount

    /**
     * Initialise by instruction (datasheet Table 9) for a supply that misses the reset: three
     * function sets with the required waits, then the configured function set, display control,
     * clear and entry mode.
     */
    fun resetByInstruction() {
        try {
            Thread.sleep(2)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        instr(0x30, 2000)
        instr(0x30)
        instr(0x30)
        initSequence()
    }

    private fun setDisplayBit(mask: Int, on: Boolean) {
        displayByte = if (on) displayByte or mask else displayByte and mask.inv()
        displayByte = (displayByte and 0x07) or CMD_DISPLAY
        instr(displayByte)
    }

    /**
     * Turn the display on or off (the DDRAM content is kept).
     *
     * @param on `true` = display on
     */
    fun display(on: Boolean) = setDisplayBit(0x04, on)

    /**
     * Show or hide the cursor (underline) and its blinking.
     *
     * @param on cursor on
     * @param blink blink on
     */
    fun cursor(on: Boolean, blink: Boolean = false) {
        setDisplayBit(0x02, on)
        setDisplayBit(0x01, blink)
    }

    /**
     * Set the entry mode: cursor direction and display shift on write.
     *
     * @param increment `true` = address + 1 after a write, `false` = address - 1
     * @param shift `true` = shift the display on every write
     */
    fun setEntryMode(increment: Boolean, shift: Boolean = false) {
        entryByte = CMD_ENTRY or (if (increment) 2 else 0) or (if (shift) 1 else 0)
        instr(entryByte)
    }

    /**
     * Shift the whole display one position (the cursor follows).
     *
     * @param right `true` = right, `false` = left
     */
    fun shiftDisplay(right: Boolean) = instr(CMD_SHIFT or 0x08 or (if (right) 0x04 else 0))

    /**
     * Shift the cursor one position.
     *
     * @param right `true` = right, `false` = left
     */
    fun shiftCursor(right: Boolean) = instr(CMD_SHIFT or (if (right) 0x04 else 0))

    /**
     * Define a user character (CGRAM) and set the address counter back to DDRAM address 0.
     * Characters 8..15 lie beyond the 6-bit Set CGRAM address, so they are reached by writing the
     * shadowed pattern of the characters below them first (the CGRAM address auto-increments past
     * 0x3F).
     *
     * @param index character code 0..15
     * @param rows 8 row patterns, 5 bits each (bit 4 = leftmost pixel); the 8th row is ORed with
     *   the cursor
     * @throws IllegalArgumentException if the index or the number of rows is invalid
     */
    fun createChar(index: Int, rows: IntArray) {
        require(index in 0..15) { "index must be 0..15" }
        require(rows.size == 8) { "rows must have 8 entries" }
        val base = index * 8
        for (i in 0 until 8) cgram[base + i] = (rows[i] and 0x1F).toByte()
        if (index < 8) {
            instr(CMD_CGRAM or base)
            data(cgram, base, 8)
        } else {
            instr(CMD_CGRAM)
            data(cgram, 0, base + 8)
        }
        instr(CMD_DDRAM)
    }

    /**
     * Write raw character codes at the cursor (one data transaction per 96 codes).
     *
     * @param codes character codes (0..255)
     */
    fun writeChars(codes: ByteArray) = data(codes)

    /**
     * Read the busy flag and the address counter (needs a connection that can read): sends the
     * control byte with R/W = 1, then reads one byte.
     *
     * @return the busy flag and the 7-bit address counter
     */
    fun readBusy(): BusyStatus {
        connection.write(byteArrayOf(0x20))
        val v = connection.read(1)[0].toInt() and 0xFF
        return BusyStatus((v and 0x80) != 0, v and 0x7F)
    }
}
