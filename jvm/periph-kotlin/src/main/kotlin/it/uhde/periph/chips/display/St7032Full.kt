package it.uhde.periph.chips.display

import it.uhde.periph.connection.CharLcdConnection

/**
 * ST7032 character LCD controller — full driver.
 *
 * Extends [St7032Minimal] with 1 or 2 lines of 8 or 16 columns at 3.3 V or 5 V, display control
 * (on/off, cursor, blink, entry mode, shift), contrast, booster, follower, bias, oscillator
 * frequency, custom characters (CGRAM), double height, ICON RAM and raw instructions.
 *
 * @param connection link to the controller
 * @param lines 1 or 2
 * @param columns 8 or 16
 * @param supply [SUPPLY_3V3] (booster on) or [SUPPLY_5V] (booster off)
 * @param contrast contrast C5..C0 0..63, or -1 for the preset of the supply
 * @throws IllegalArgumentException for unsupported lines, columns or supply
 */
class St7032Full(
    connection: CharLcdConnection,
    lines: Int = 2,
    columns: Int = 16,
    supply: Int = SUPPLY_3V3,
    contrast: Int = -1,
) : St7032Minimal(connection, lines, columns, supply, contrast) {

    private fun setDisplayBit(mask: Int, on: Boolean) {
        displayControl = if (on) displayControl or mask else displayControl and mask.inv()
        displayControl = (displayControl and 0x07) or CMD_DISPLAY
        instr(displayControl)
    }

    /**
     * Turn the display on or off (the DDRAM content is kept).
     *
     * @param on display on
     */
    fun display(on: Boolean) = setDisplayBit(0x04, on)

    /**
     * Show or hide the underline cursor and the blinking block.
     *
     * @param on underline cursor
     * @param blink blinking character block
     */
    fun cursor(on: Boolean, blink: Boolean = false) {
        setDisplayBit(0x02, on)
        setDisplayBit(0x01, blink)
    }

    /**
     * Set the entry mode: cursor direction and display shift on write.
     *
     * @param increment cursor moves right (address + 1) when true
     * @param shift shift the display on every write
     */
    fun setEntryMode(increment: Boolean, shift: Boolean = false) {
        entry = CMD_ENTRY or (if (increment) 2 else 0) or (if (shift) 1 else 0)
        instr(entry)
    }

    /**
     * Shift the cursor one position.
     *
     * @param right right when true, left otherwise
     */
    fun shiftCursor(right: Boolean) = instr(CMD_SHIFT or (if (right) 0x04 else 0))

    /**
     * Shift the whole display one position (the cursor follows).
     *
     * @param right right when true, left otherwise
     */
    fun shiftDisplay(right: Boolean) = instr(CMD_SHIFT or 0x08 or (if (right) 0x04 else 0))

    /** Return the cursor and a shifted display to the home position (2 ms). */
    fun returnHome() = home()

    /**
     * Set a raw DDRAM address (for use with display shift).
     *
     * @param address DDRAM address 0..0x7F
     */
    fun setDdramAddress(address: Int) = setDdram(address)

    private fun extBegin() = instr(function(1))

    private fun extEnd() = instr(function(0))

    /**
     * Set the contrast C5..C0.
     *
     * @param value contrast 0..63
     */
    fun setContrast(value: Int) {
        contrastBits = value and 0x3F
        extBegin()
        instr(powerByte())
        instr(CMD_CONTRAST or (contrastBits and 0x0F))
        extEnd()
    }

    /**
     * Switch the voltage booster on or off (needed at 3.3 V).
     *
     * @param on booster on
     */
    fun setBooster(on: Boolean) {
        bon = if (on) 1 else 0
        extBegin()
        instr(powerByte())
        extEnd()
    }

    /**
     * Set the voltage follower and the V0 amplification.
     *
     * @param on follower on
     * @param ratio Rab2..Rab0 0..7: 1 + Rb/Ra = 1, 1.25, 1.5, 1.8, 2, 2.5, 3, 3.75
     */
    fun setFollower(on: Boolean, ratio: Int) {
        fon = if (on) 1 else 0
        rab = ratio and 7
        extBegin()
        instr(CMD_FOLLOWER or (fon shl 3) or rab)
        extEnd()
    }

    /**
     * Set the LCD bias: 1/5 (default) or 1/4. The oscillator frequency is kept.
     *
     * @param quarter 1/4 bias when true, 1/5 otherwise
     */
    fun setBias(quarter: Boolean) {
        bs = if (quarter) 1 else 0
        extBegin()
        instr(biasByte())
        extEnd()
    }

    /**
     * Set the internal oscillator frequency F2..F0; the bias is kept.
     *
     * @param value 0..7 (about 120 Hz at 0 to 347 Hz at 7 frame frequency, 4 = 183 Hz)
     */
    fun setOscFrequency(value: Int) {
        f = value and 7
        extBegin()
        instr(biasByte())
        extEnd()
    }

    /**
     * Define a user character (CGRAM) and restore the DDRAM address.
     *
     * @param index character code 0..7
     * @param rows 8 row patterns, 5 bits each (bit 4 = leftmost pixel)
     */
    fun createChar(index: Int, rows: IntArray) {
        val saved = addr
        instr(CMD_CGRAM or ((index and 7) shl 3))
        for (i in 0 until 8) data(rows[i] and 0x1F)
        setDdram(saved)
    }

    /**
     * Double-height font: one line of `columns` characters, only row 0 addressable. On switches
     * to 1-line mode (`N = 0`, `DH = 1`); off restores `N` for the line count and `DH = 0`. The
     * cursor goes to (0, 0); DDRAM is not cleared.
     *
     * @param on double height on
     */
    fun setDoubleHeight(on: Boolean) {
        if (on) {
            n = 0
            dh = 1
        } else {
            n = physN
            dh = 0
        }
        instr(function(0))
        setDdram(0)
    }

    /**
     * Turn the ICON display on or off (the reference module has no icons).
     *
     * @param on ICON display on
     */
    fun icon(on: Boolean) {
        ion = if (on) 1 else 0
        extBegin()
        instr(powerByte())
        extEnd()
    }

    /**
     * Write one ICON RAM byte.
     *
     * @param address ICON RAM address 0..15
     * @param value byte to store
     */
    fun writeIcon(address: Int, value: Int) {
        val saved = addr
        extBegin()
        instr(CMD_ICONADDR or (address and 0x0F))
        data(value)
        extEnd()
        setDdram(saved)
    }

    /**
     * Send any instruction byte; waits 2 ms for `0x01..0x03`, else 30 us.
     *
     * @param instruction instruction byte
     */
    fun sendCommand(instruction: Int) {
        val b = instruction and 0xFF
        instr(b, if (b in 1..3) 2000 else 30)
    }

    /**
     * Send any data byte and wait 30 us.
     *
     * @param value data byte
     */
    fun sendData(value: Int) = writeChar(value)

    companion object {
        /** 3.3 V supply, booster on. */
        const val SUPPLY_3V3 = 0

        /** 5 V supply, booster off. */
        const val SUPPLY_5V = 1
    }
}
