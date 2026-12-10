package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * SSD1315 OLED controller-driver — full driver (I2C).
 *
 * Extends [SSD1306Full] (inherited unchanged: drawing, display control, flip, start line, offset, multiplex, clock,
 * addressing mode, scroll area, scroll start / stop, raw commands) and overrides what differs on the SSD1315:
 * contrast range, pre-charge units, VCOMH mask, charge pump voltages and the two column-windowed scroll setups.
 * New: internal IREF, content scroll, fade / blink and zoom.
 *
 * @param bus transport (use the public constructor with a [Connection])
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 16..64
 * @param externalVcc true when the board supplies VCC (the charge pump stays off)
 * @param internalIref [IREF_EXTERNAL], [IREF_19_UA] or [IREF_30_UA]
 */
open class SSD1315Full protected constructor(
    bus: MonoOledBus,
    width: Int,
    height: Int,
    externalVcc: Boolean,
    internalIref: Int,
) : SSD1306Full(bus, width, height, externalVcc, SSD1315Minimal.profile(internalIref)) {

    /** Construct on an I2C connection at 0x3C or 0x3D and run the initialisation sequence (about 120 ms). */
    constructor(
        connection: Connection,
        width: Int = 128,
        height: Int = HEIGHT,
        externalVcc: Boolean = false,
        internalIref: Int = IREF_EXTERNAL,
    ) : this(MonoOledI2cBus(connection), width, height, externalVcc, internalIref)

    companion object {
        /** Charge pump 7.5 V. */
        const val PUMP_7V5 = 7.5
        /** Charge pump 8.5 V (needs VBAT >= 3.6 V). */
        const val PUMP_8V5 = 8.5
        /** Charge pump 9.0 V (needs VBAT >= 3.8 V). */
        const val PUMP_9V0 = 9.0
        /** Fade mode: disabled (restores the RAM output). */
        const val FADE_OFF = 0
        /** Fade mode: fade out to all pixels off. */
        const val FADE_FADE = 1
        /** Fade mode: fade out, then in, repeating. */
        const val FADE_BLINK = 2
        /** Keep the external IREF resistor (reset state). */
        const val IREF_EXTERNAL = SSD1315Minimal.IREF_EXTERNAL
        /** Internal IREF of 19 uA. */
        const val IREF_19_UA = SSD1315Minimal.IREF_19_UA
        /** Internal IREF of 30 uA. */
        const val IREF_30_UA = SSD1315Minimal.IREF_30_UA

        private fun precharge(dclk: Int): Int = ((dclk + 1) / 2).coerceIn(1, 15)
    }

    private var comAlternative: Boolean = height > 32

    /** Set the segment output current; `0x00` is invalid on this chip and is raised to 1 (1..255, reset 0x7F). */
    override fun setContrast(value: Int) = command(CMD_CONTRAST, value.coerceIn(1, 255))

    /** Set the pre-charge periods in DCLK (units of 2 DCLK; odd values round up), 2..30 each (reset 4 + 4). */
    override fun setPrecharge(phase1: Int, phase2: Int) =
        command(CMD_PRECHARGE, (precharge(phase2) shl 4) or precharge(phase1))

    /** Set the VCOMH deselect level (only bits 5:4 used; reset 0x20). */
    override fun setVcomh(value: Int) = command(CMD_VCOMH, value and 0x30)

    /** Enable the internal charge pump at 7.5 V, or disable it (takes effect with the display on). */
    override fun setChargePump(enabled: Boolean) = setChargePump(enabled, PUMP_7V5)

    /**
     * Enable or disable the internal charge pump (send before `setDisplay(true)`): [voltage] is [PUMP_7V5],
     * [PUMP_8V5] or [PUMP_9V0].
     *
     * @throws IllegalArgumentException if [voltage] is not one of the three values
     */
    fun setChargePump(enabled: Boolean, voltage: Double) {
        val code = when (voltage) {
            PUMP_7V5 -> 0x14
            PUMP_8V5 -> 0x94
            PUMP_9V0 -> 0x95
            else -> throw IllegalArgumentException("voltage must be 7.5, 8.5 or 9.0")
        }
        command(CMD_CHARGE_PUMP, if (enabled) code else 0x10)
    }

    /** Select the COM pin configuration (zoom needs the alternative one; the choice is remembered). */
    override fun setComConfig(alternative: Boolean, remap: Boolean) {
        comAlternative = alternative
        super.setComConfig(alternative, remap)
    }

    /** Horizontal scroll over all columns (see the full overload). */
    override fun setScrollHorizontal(right: Boolean, startPage: Int, endPage: Int, interval: Int) =
        setScrollHorizontal(right, startPage, endPage, interval, 0, 127)

    /**
     * Set up a horizontal scroll, one column per step (start with [scrollStart]); [interval] is a table index 0..7 =
     * 6, 32, 64, 128, 3, 4, 5, 2 frames per step; [startCol]..[endCol] (0..127) is the scrolled window.
     */
    fun setScrollHorizontal(right: Boolean, startPage: Int, endPage: Int, interval: Int, startCol: Int, endCol: Int) =
        command(if (right) 0x26 else 0x27, 0x00, startPage and 7, interval and 7, endPage and 7, startCol and 0x7F, endCol and 0x7F)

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

    /** Select the internal ([enabled]) or the external IREF; [microamps] is 19 or 30. Send with the display off. */
    fun setInternalIref(enabled: Boolean, microamps: Int) =
        command(0xAD, (if (enabled) 0x10 else 0x00) or (if (microamps == 30) 0x20 else 0x00))

    /**
     * Scroll the RAM content of a window by exactly one column; the host then writes the new column at the window
     * edge. Waits 20 ms (two frame periods) so consecutive calls are safe.
     */
    fun scrollContent(right: Boolean, startPage: Int, endPage: Int, startCol: Int, endCol: Int) {
        command(if (right) 0x2C else 0x2D, 0x00, startPage and 7, 0x01, endPage and 7, startCol and 0x7F, endCol and 0x7F)
        sleepMs(20)
    }

    /**
     * Select fade out / blinking of the whole display: [mode] is [FADE_OFF], [FADE_FADE] or [FADE_BLINK]; [interval]
     * 0..15 (one step takes 8 * (interval + 1) frames).
     *
     * @throws IllegalArgumentException if [mode] is unknown
     */
    fun setFade(mode: Int, interval: Int) {
        require(mode in FADE_OFF..FADE_BLINK) { "mode must be FADE_OFF, FADE_FADE or FADE_BLINK" }
        command(0x23, intArrayOf(0x00, 0x20, 0x30)[mode] or (interval and 0x0F))
    }

    /**
     * Zoom in: rows 0..31 are shown on two display rows each.
     *
     * @throws IllegalStateException if the sequential COM configuration is active
     */
    fun setZoom(on: Boolean) {
        check(!on || comAlternative) { "zoom needs the alternative COM configuration; call setComConfig(true)" }
        command(0xD6, if (on) 1 else 0)
    }
}
