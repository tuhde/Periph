package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * ST7735 colour TFT controller — full driver.
 *
 * Adds the generic operations of [MipiTftFullOps] and the ST7735 frame rate,
 * inversion, voltage and gamma settings. Arguments out of range throw
 * [IllegalArgumentException]. Constructor parameters as [St7735Minimal].
 */
class St7735Full(
    connection: DisplayConn,
    panel: Panel = Panel.GREEN_128X160,
    rotation: Int = 0,
    width: Int = 0,
    height: Int = 0,
    xOffset: Int = -1,
    yOffset: Int = -1,
    invert: Boolean? = null,
    bgr: Boolean? = null,
) : St7735Minimal(connection, panel, rotation, width, height, xOffset, yOffset, invert, bgr), MipiTftFullOps {

    override val tft: MipiTftMinimal
        get() = this

    private companion object {
        const val CMD_FRMCTR1 = 0xB1
        const val CMD_INVCTR = 0xB4
        const val CMD_PWCTR1 = 0xC0
        const val CMD_PWCTR2 = 0xC1
        const val CMD_VMCTR1 = 0xC5
        const val CMD_GMCTRP1 = 0xE0
        const val CMD_GMCTRN1 = 0xE1
    }

    /**
     * Frame rate in normal mode: 850 kHz / ((2 * rtna + 40) * (lines + front + back + 2)),
     * [rtna] 0..15, porches [front] and [back] 1..63 lines (the initialisation uses 1, 44, 45).
     */
    fun setFrameRate(rtna: Int, front: Int = 44, back: Int = 45) {
        require(rtna in 0..15 && front in 1..63 && back in 1..63) { "frame rate values out of range" }
        command(CMD_FRMCTR1, rtna, front, back)
    }

    /** Column (`true`) or dot (`false`) inversion in normal, idle and partial mode. */
    fun setInversionControl(normal: Boolean, idle: Boolean, partial: Boolean) {
        command(CMD_INVCTR, (if (normal) 4 else 0) or (if (idle) 2 else 0) or (if (partial) 1 else 0))
    }

    /** Analog supply and grayscale reference levels: [avdd] 0..7, [vrhp] and [vrhn] 0..31. */
    fun setPowerControl(avdd: Int, vrhp: Int, vrhn: Int) {
        require(avdd in 0..7 && vrhp in 0..31 && vrhn in 0..31) { "power control values out of range" }
        command(CMD_PWCTR1, (avdd shl 5) or vrhp, vrhn, 0x84)
    }

    /** Gate supply levels: [vgh25] 0..3, [vgl] 0..3, [vgh] 0..2. */
    fun setGateVoltage(vgh25: Int, vgl: Int, vgh: Int) {
        require(vgh25 in 0..3 && vgl in 0..3 && vgh in 0..2) { "gate voltage codes out of range" }
        command(CMD_PWCTR2, (vgh25 shl 6) or (vgl shl 2) or vgh)
    }

    /** VCOM = -(0.425 V + 0.025 V * code), code 0..63. */
    fun setVcom(code: Int) {
        require(code in 0..63) { "VCOM code must be 0..63" }
        command(CMD_VMCTR1, code)
    }

    /** Load the positive and negative gamma correction curves (16 bytes each). */
    fun setGammaTable(positive: ByteArray, negative: ByteArray) {
        require(positive.size == 16 && negative.size == 16) { "gamma tables have 16 bytes" }
        connection.sendCommand(CMD_GMCTRP1, positive.copyOf())
        connection.sendCommand(CMD_GMCTRN1, negative.copyOf())
    }
}
