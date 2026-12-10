package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * SSD1312 OLED controller-driver — full driver (I2C).
 *
 * Extends [SSD1306Full] (inherited unchanged: drawing, display control, flip, start line, offset, multiplex, clock,
 * raw commands) and overrides what differs on the SSD1312: contrast range, pre-charge units, VCOMH mask, charge pump
 * voltages, the SEG pin configuration ([setComConfig]) and the addressing modes. The scroll methods throw
 * [UnsupportedOperationException] (the commands are not documented for this chip). New: internal IREF and command
 * lock.
 *
 * @param bus transport (use the public constructor with a [Connection])
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 16..64
 * @param externalVcc true when the board supplies VCC (the charge pump stays off)
 * @param internalIref true to select the internal IREF
 */
open class SSD1312Full protected constructor(
    bus: MonoOledBus,
    width: Int,
    height: Int,
    externalVcc: Boolean,
    internalIref: Boolean,
) : SSD1306Full(bus, width, height, externalVcc, SSD1312Minimal.profile(internalIref)) {

    /** Construct on an I2C connection at 0x3C or 0x3D and run the initialisation sequence (about 120 ms). */
    constructor(
        connection: Connection,
        width: Int = 128,
        height: Int = HEIGHT,
        externalVcc: Boolean = false,
        internalIref: Boolean = false,
    ) : this(MonoOledI2cBus(connection), width, height, externalVcc, internalIref)

    companion object {
        /** Page addressing (reset default, used by `show()`). */
        const val ADDR_PAGE_MODE = ADDR_PAGE
        /** COM-Page H-mode (`0x20 0x01`), the SSD1306's vertical addressing. */
        const val ADDR_COM_PAGE = ADDR_VERTICAL
        /** SEG-Page H-mode (`0x20 0x09`): raw data only, `show()` is refused. */
        const val ADDR_SEG_PAGE = 3

        private fun precharge(dclk: Int): Int = ((dclk + 1) / 2).coerceIn(1, 15)
    }

    private var segPage: Boolean = false

    override fun checkRamAccess() {
        if (segPage) throw UnsupportedOperationException("show() is not available in SEG-Page mode")
        super.checkRamAccess()
    }

    /** Set the segment output current; `0x00` is invalid on this chip and is raised to 1 (1..255, reset 0x7F). */
    override fun setContrast(value: Int) = command(CMD_CONTRAST, value.coerceIn(1, 255))

    /** Set the pre-charge periods in DCLK (units of 2 DCLK; odd values round up), 2..30 each (reset 4 + 4). */
    override fun setPrecharge(phase1: Int, phase2: Int) =
        command(CMD_PRECHARGE, (precharge(phase2) shl 4) or precharge(phase1))

    /** Set the VCOMH deselect level (only bits 5:4 used; reset 0x20). */
    override fun setVcomh(value: Int) = command(CMD_VCOMH, value and 0x30)

    /** Enable the internal charge pump at 7.5 V, or disable it (takes effect with the display on). */
    override fun setChargePump(enabled: Boolean) = setChargePump(enabled, 7.5)

    /**
     * Enable or disable the internal charge pump (send before `setDisplay(true)`): [voltage] is 7.5, 8.0, 9.0 or 10.0.
     *
     * @throws IllegalArgumentException if [voltage] is not one of the four values
     */
    fun setChargePump(enabled: Boolean, voltage: Double) {
        val code = when (voltage) {
            7.5 -> 0x12
            8.0 -> 0x52
            9.0 -> 0x72
            10.0 -> 0x92
            else -> throw IllegalArgumentException("voltage must be 7.5, 8.0, 9.0 or 10.0")
        }
        command(CMD_CHARGE_PUMP, if (enabled) code else 0x10)
    }

    /** Select the SEG pin configuration (`0xDA`; the name is kept for API compatibility): [alternative] = odd / even (reset); [remap] swaps SEG left / right. */
    override fun setComConfig(alternative: Boolean, remap: Boolean) =
        command(CMD_COM, (if (alternative) 0x10 else 0x00) or (if (remap) 0x20 else 0x00))

    /**
     * Select the RAM addressing mode: [ADDR_PAGE_MODE] (reset), [ADDR_COM_PAGE] or [ADDR_SEG_PAGE] (raw data only;
     * `show()` is then refused).
     *
     * @throws IllegalArgumentException if the mode is unknown (horizontal addressing does not exist)
     */
    override fun setAddressingMode(newMode: Int) {
        val code = when (newMode) {
            ADDR_PAGE_MODE -> 0x02
            ADDR_COM_PAGE -> 0x01
            ADDR_SEG_PAGE -> 0x09
            else -> throw IllegalArgumentException("mode must be ADDR_PAGE_MODE, ADDR_COM_PAGE or ADDR_SEG_PAGE")
        }
        command(CMD_ADDR_MODE, code)
        segPage = newMode == ADDR_SEG_PAGE
        mode = if (segPage) ADDR_VERTICAL else newMode
    }

    /** Not supported. @throws UnsupportedOperationException always */
    override fun setScrollHorizontal(right: Boolean, startPage: Int, endPage: Int, interval: Int): Unit =
        throw UnsupportedOperationException("scrolling is not documented for the SSD1312")

    /** Not supported. @throws UnsupportedOperationException always */
    override fun setScrollVertical(right: Boolean, startPage: Int, endPage: Int, interval: Int, rows: Int): Unit =
        throw UnsupportedOperationException("scrolling is not documented for the SSD1312")

    /** Not supported. @throws UnsupportedOperationException always */
    override fun setScrollArea(topFixed: Int, scrollRows: Int): Unit =
        throw UnsupportedOperationException("scrolling is not documented for the SSD1312")

    /** Not supported. @throws UnsupportedOperationException always */
    override fun scrollStart(): Unit = throw UnsupportedOperationException("scrolling is not documented for the SSD1312")

    /** Not supported. @throws UnsupportedOperationException always */
    override fun scrollStop(): Unit = throw UnsupportedOperationException("scrolling is not documented for the SSD1312")

    /** Select the internal (`0xAD 0x50`) or the external (`0xAD 0x40`) IREF. Send with the display off. */
    fun setInternalIref(enabled: Boolean) = command(0xAD, if (enabled) 0x50 else 0x40)

    /** Lock (`0xFD 0x16`) or unlock (`0xFD 0x12`) the command interface; while locked only the unlock is accepted. */
    fun setCommandLock(lock: Boolean) = command(0xFD, if (lock) 0x16 else 0x12)
}
