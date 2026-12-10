package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * SSD1309 OLED controller-driver — full driver (I2C).
 *
 * Extends [SSD1306Full] (inherited unchanged: drawing, contrast, display control, flip, start line, offset,
 * multiplex, clock, pre-charge, COM configuration, addressing mode, scroll area, scroll start / stop, raw commands)
 * and overrides what differs on the SSD1309: VCOMH mask, no charge pump and the two column-windowed scroll setups
 * with their own interval table. New: content scroll, GPIO and command lock.
 *
 * @param bus transport (use the public constructor with a [Connection])
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 16..64
 * @param externalVcc must be true (the chip has no charge pump)
 */
open class SSD1309Full protected constructor(
    bus: MonoOledBus,
    width: Int,
    height: Int,
    externalVcc: Boolean,
) : SSD1306Full(bus, width, height, SSD1309Minimal.requireExternal(externalVcc), SSD1309Minimal.PROFILE_1309) {

    /** Construct on an I2C connection at 0x3C or 0x3D and run the initialisation sequence (about 100 ms). */
    constructor(
        connection: Connection,
        width: Int = 128,
        height: Int = HEIGHT,
        externalVcc: Boolean = true,
    ) : this(MonoOledI2cBus(connection), width, height, externalVcc)

    /** Set the VCOMH deselect level (only bits 5:2 used; reset 0x34). */
    override fun setVcomh(value: Int) = command(CMD_VCOMH, value and 0x3C)

    /**
     * Does nothing for `false` (the chip has no charge pump; `0x8D` is never sent).
     *
     * @throws UnsupportedOperationException if [enabled] is true
     */
    override fun setChargePump(enabled: Boolean) {
        if (enabled) throw UnsupportedOperationException("the SSD1309 has no charge pump")
    }

    /** Horizontal scroll over all columns (see the full overload). */
    override fun setScrollHorizontal(right: Boolean, startPage: Int, endPage: Int, interval: Int) =
        setScrollHorizontal(right, startPage, endPage, interval, 0, 127)

    /**
     * Set up a horizontal scroll, one column per step (start with [scrollStart]); [interval] is a table index 0..7 =
     * 5, 64, 128, 256, 2, 3, 4, 1 frames per step; [startCol]..[endCol] (0..127) is the scrolled window.
     */
    fun setScrollHorizontal(right: Boolean, startPage: Int, endPage: Int, interval: Int, startCol: Int, endCol: Int) =
        command(if (right) 0x26 else 0x27, 0x00, startPage and 7, interval and 7, endPage and 7, 0x00, startCol and 0x7F, endCol and 0x7F)

    /** Vertical + horizontal scroll over all columns, one column per step (see the full overload). */
    override fun setScrollVertical(right: Boolean, startPage: Int, endPage: Int, interval: Int, rows: Int) =
        setScrollVertical(right, startPage, endPage, interval, rows, 1, 0, 127)

    /**
     * Set up a vertical + horizontal scroll: [rows] 0..63 per step (0 = pure horizontal), [columns] 1 = also one
     * column per step; [startCol]..[endCol] (0..127) is the scrolled window.
     */
    fun setScrollVertical(
        right: Boolean, startPage: Int, endPage: Int, interval: Int, rows: Int, columns: Int, startCol: Int, endCol: Int,
    ) = command(
        if (right) 0x29 else 0x2A, if (columns != 0) 1 else 0, startPage and 7, interval and 7, endPage and 7,
        rows and 0x3F, startCol and 0x7F, endCol and 0x7F,
    )

    /**
     * Scroll the RAM content of a window by exactly one column; the host then writes the new column at the window
     * edge. Waits 20 ms (two frame periods) so consecutive calls are safe.
     */
    fun scrollContent(right: Boolean, startPage: Int, endPage: Int, startCol: Int, endCol: Int) {
        command(if (right) 0x2C else 0x2D, 0x00, startPage and 7, 0x01, endPage and 7, 0x00, startCol and 0x7F, endCol and 0x7F)
        sleepMs(20)
    }

    /** Configure the GPIO pin: 0 HiZ / input off, 1 HiZ / input on, 2 output low (reset), 3 output high. */
    fun setGpio(mode: Int) = command(0xDC, mode and 3)

    /** Lock (`0xFD 0x16`) or unlock (`0xFD 0x12`) the command interface; while locked only the unlock is accepted. */
    fun setCommandLock(lock: Boolean) = command(0xFD, if (lock) 0x16 else 0x12)
}
