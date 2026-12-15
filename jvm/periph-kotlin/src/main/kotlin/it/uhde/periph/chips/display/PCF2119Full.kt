package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * PCF2119x / PCF2113x — character LCD controller/driver with icons (full driver).
 *
 * Extends [PCF2119Minimal] with the display layouts, display control (on/off, cursor, blink,
 * entry mode, shifts), the LCD voltage generator (character and icon voltage, stages,
 * temperature coefficient), 160 / 120 icons with blink, mirroring, 16 user characters (CGRAM),
 * raw character writes, re-initialisation and the optional busy-flag read-back.
 *
 * Characters 0..3 (PCF2113: 0..2) of the CGRAM are the icon patterns, 4..7 (4..6) the blink
 * phase of the icons; [createChar] on these codes overwrites icons.
 *
 * @param connection I2C connection bound to the PCF2119 address (400 kHz maximum)
 * @param variant 2119 or 2113
 * @param charset character ROM of the type number: A, D, F, I, R, S (PCF2119) or A, D, E, W (PCF2113)
 * @param vlcd internal LCD voltage in volts (2.2 .. 6.5), or 0 to leave the generator off
 */
class PCF2119Full(
    connection: Connection,
    variant: Int = 2119,
    charset: String = "A",
    vlcd: Double = 0.0
) : PCF2119Minimal(connection, variant, charset, vlcd) {

    /** Busy flag and address counter returned by [readBusy]. */
    data class BusyStatus(val busy: Boolean, val address: Int)

    /**
     * Select the display layout (Function set); updates [rows] and [columns].
     *
     * @param layout [LAYOUT_2_LINES], [LAYOUT_1_LINE] or [LAYOUT_1_LINE_MUX9]
     * @throws IllegalArgumentException if the layout is invalid (nothing is sent)
     */
    fun configure(layout: Int) {
        require(layout in LAYOUT_2_LINES..LAYOUT_1_LINE_MUX9) { "layout must be one of the LAYOUT_* constants" }
        this.layout = layout
        applyLayout()
        instr(functionByte(0), 40)
    }

    /**
     * Run the initialisation sequence again with the current layout and voltage settings.
     * Clears the text, the CGRAM and the icons.
     */
    fun resetByInstruction() {
        icons.fill(0)
        iblink.fill(0)
        initSequence()
    }

    private fun setDisplayBit(mask: Int, on: Boolean) {
        display = if (on) (display or mask) else (display and mask.inv())
        display = (display and 0x07) or CMD_DISPLAY
        instr(display, 40)
    }

    /**
     * Turn the display on or off (the DDRAM content is kept; the voltage generator stops).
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
        entry = CMD_ENTRY or (if (increment) 2 else 0) or (if (shift) 1 else 0)
        instr(entry, 40)
    }

    /**
     * Shift the whole display one position (the cursor follows).
     *
     * @param right `true` = right, `false` = left
     */
    fun shiftDisplay(right: Boolean) = instr(CMD_SHIFT or 0x08 or (if (right) 0x04 else 0), 40)

    /**
     * Shift the cursor one position.
     *
     * @param right `true` = right, `false` = left
     */
    fun shiftCursor(right: Boolean) {
        ddram = (ddram + (if (right) 1 else -1)) and 0x7F
        instr(CMD_SHIFT or (if (right) 0x04 else 0), 40)
    }

    /** Instruction(s) of the extended table: Function set H = 1, the instructions, Function set H = 0. */
    private fun ext(vararg instructions: Int) {
        instr(functionByte(1), 40)
        for (b in instructions) instr(b, 40)
        instr(functionByte(0), 40)
    }

    /**
     * Set the LCD voltage VA of the character mode.
     *
     * @param volts 2.2 .. 6.5 V (never above 6.5 V), or 0 to switch the generator off (external VLCD supply)
     * @throws IllegalArgumentException if [volts] is out of range (nothing is sent)
     */
    fun setVlcd(volts: Double) {
        va = if (volts == 0.0) 0 else vlcdCode(volts)
        ext(0x80 or va)
    }

    /**
     * Set the LCD voltage VB used in the icon mode.
     *
     * @param volts 2.2 .. 6.5 V, or 0 for generator off
     * @throws IllegalArgumentException if [volts] is out of range (nothing is sent)
     */
    fun setIconVlcd(volts: Double) {
        vb = if (volts == 0.0) 0 else vlcdCode(volts)
        ext(0xC0 or vb)
    }

    /**
     * Set the number of stages of the high-voltage generator.
     *
     * @param stages 2, 3 or 4 (reset value 4)
     * @throws IllegalArgumentException if [stages] is not 2, 3 or 4
     */
    fun setVoltageMultiplier(stages: Int) {
        require(stages in 2..4) { "stages must be 2, 3 or 4" }
        this.stages = stages
        ext(0x40 or (stages - 2))
    }

    /**
     * Set the temperature coefficient of the LCD voltage.
     *
     * @param level 0..3 = -0.16, -0.18, -0.21, -0.24 %/K
     * @throws IllegalArgumentException if [level] is out of range
     */
    fun setTemperatureCoefficient(level: Int) {
        require(level in 0..3) { "level must be 0..3" }
        tc = level
        ext(0x10 or TC_CODE[level])
    }

    /**
     * Mirror the display columns and/or rows (both = rotate by 180 degrees).
     *
     * @param mirrorColumns `true` = mirror the columns (P)
     * @param mirrorRows `true` = mirror the rows (Q)
     */
    fun setOrientation(mirrorColumns: Boolean, mirrorRows: Boolean) {
        dispCfg = (if (mirrorColumns) 2 else 0) or (if (mirrorRows) 1 else 0)
        ext(0x04 or dispCfg)
    }

    /**
     * Select the split-screen column connection (L bit).
     *
     * @param mirrored `true` = mirrored connection, `false` = standard
     */
    fun setScreen(mirrored: Boolean) {
        screen = if (mirrored) 1 else 0
        ext(0x02 or screen)
    }

    /** Write [data] into the CGRAM from [address] (0..127) and restore the DDRAM address. */
    private fun cgramWrite(address: Int, data: ByteArray) {
        val fix = (entry and 3) != 2
        if (fix) instr(0x06, 40)
        instr(CMD_DDRAM or (address and 0x40), 40)
        instr(CMD_CGRAM or (address and 0x3F), 40)
        data(data)
        instr(CMD_DDRAM or ddram, 40)
        if (fix) instr(entry, 40)
    }

    private fun writeOddPhase(start: Int, count: Int) {
        cgramWrite(32 + start, ByteArray(count) { (icons[start + it] and iblink[start + it].inv() and 0x1F).toByte() })
    }

    /**
     * Define a user character (CGRAM) and restore the DDRAM address.
     *
     * @param index character code 0..15 (0..3 / 4..7 double as icon patterns)
     * @param rows 8 row patterns, 5 bits each (bit 4 = leftmost pixel); the 8th row is ORed with the cursor
     * @throws IllegalArgumentException if [index] is out of range or [rows] does not have 8 entries
     */
    fun createChar(index: Int, rows: IntArray) {
        require(index in 0..15) { "index must be 0..15" }
        require(rows.size == 8) { "rows must have 8 entries" }
        cgramWrite(index * 8, ByteArray(8) { (rows[it] and 0x1F).toByte() })
    }

    /**
     * Set the icon control bits IM, IB and DM. Switching the blink on writes the blink-phase icon
     * bytes. `direct = true` sets VLCD = VDD2 and must NOT be used with an external VLCD supply.
     *
     * @param iconsOnly `true` = icon-only mode (MUX 1:2)
     * @param blink `true` = icon blink enabled
     * @param direct `true` = direct mode
     */
    fun setIconMode(iconsOnly: Boolean, blink: Boolean = false, direct: Boolean = false) {
        val wasBlinking = (iconCtl and 2) != 0
        iconCtl = (if (iconsOnly) 4 else 0) or (if (blink) 2 else 0) or (if (direct) 1 else 0)
        ext(0x08 or iconCtl)
        if (blink && !wasBlinking) writeOddPhase(0, iaddr)
    }

    /**
     * Switch one icon on or off.
     *
     * @param index icon 0..159 (PCF2113: 0..119)
     * @param on `true` = icon on
     * @param blink `true` = the icon blinks while the icon blink is enabled ([setIconMode])
     * @throws IllegalArgumentException if [index] is out of range
     */
    fun setIcon(index: Int, on: Boolean, blink: Boolean = false) {
        require(index in 0 until nicons) { "icon index out of range" }
        val a = index / 5
        val bit = 1 shl (4 - index % 5)
        icons[a] = if (on) icons[a] or bit else icons[a] and bit.inv()
        iblink[a] = if (on && blink) iblink[a] or bit else iblink[a] and bit.inv()
        cgramWrite(a, byteArrayOf(icons[a].toByte()))
        if ((iconCtl and 2) != 0) writeOddPhase(a, 1)
    }

    /** Switch all icons off. */
    fun clearIcons() {
        icons.fill(0)
        iblink.fill(0)
        cgramWrite(0, ByteArray(iaddr))
        if ((iconCtl and 2) != 0) writeOddPhase(0, iaddr)
    }

    /**
     * Write raw character codes at the cursor (one data transaction per 96 codes).
     *
     * @param codes character codes (0..255)
     */
    fun writeChars(codes: ByteArray) {
        data(codes)
        advance(codes.size)
    }

    /**
     * Read the busy flag and the address counter (needs a connection that can read): writes the
     * control byte `0x00`, then reads one byte without releasing the bus.
     *
     * @return the busy flag and the 7-bit address counter
     */
    fun readBusy(): BusyStatus {
        val value = connection.writeRead(byteArrayOf(0x00), 1)[0].toInt() and 0xFF
        return BusyStatus((value and 0x80) != 0, value and 0x7F)
    }
}
