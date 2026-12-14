package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * ILI9341 colour TFT controller — full driver.
 *
 * Adds the generic operations of [MipiTftFullOps] and the ILI9341 brightness,
 * frame rate, inversion control, voltage and gamma settings. Arguments out of
 * range throw [IllegalArgumentException]. Parameters as in [Ili9341Minimal].
 */
class Ili9341Full(
    connection: DisplayConn,
    rotation: Int = 0,
    mirrorX: Boolean = true,
    invert: Boolean = false,
    bgr: Boolean = true,
) : Ili9341Minimal(connection, rotation, mirrorX, invert, bgr), MipiTftFullOps {

    override val tft: MipiTftMinimal
        get() = this

    private companion object {
        const val CMD_WRDISBV = 0x51
        const val CMD_WRCTRLD = 0x53
        const val CMD_WRCABC = 0x55
        const val CMD_FRMCTR1 = 0xB1
        const val CMD_INVTR = 0xB4
        const val CMD_PWCTR1 = 0xC0
        const val CMD_PWCTR2 = 0xC1
        const val CMD_VMCTR1 = 0xC5
        const val CMD_VMCTR2 = 0xC7
        const val CMD_PGAMCTRL = 0xE0
        const val CMD_NGAMCTRL = 0xE1
    }

    /** Display brightness 0..255 on the LEDPWM pin, with brightness control enabled. */
    fun setBrightness(value: Int) {
        require(value in 0..255) { "brightness must be 0..255" }
        command(CMD_WRDISBV, value)
        command(CMD_WRCTRLD, 0x24)
    }

    /** Content-adaptive brightness: 0 off, 1 user interface, 2 still picture, 3 moving image. */
    fun setContentAdaptive(mode: Int) {
        require(mode in 0..3) { "mode must be 0..3" }
        command(CMD_WRCABC, mode)
    }

    /** Frame rate in normal mode: 615 kHz / (rtna * 2^diva * 324), rtna 16..31, diva 0..3. */
    fun setFrameRate(rtna: Int, diva: Int = 0) {
        require(rtna in 16..31 && diva in 0..3) { "frame rate values out of range" }
        command(CMD_FRMCTR1, diva, rtna)
    }

    /**
     * Line/column or frame inversion of the panel drive per mode (INVTR). This is
     * the drive scheme, not the picture inversion of `setInversion`.
     */
    fun setInversionControl(normal: Boolean, idle: Boolean, partial: Boolean) {
        command(CMD_INVTR, (if (normal) 0x04 else 0) or (if (idle) 0x02 else 0) or (if (partial) 0x01 else 0))
    }

    /** Grayscale voltage (vrh 3..63, GVDD = 3.00 V + 0.05 V * (vrh - 3)) and step-up factors (bt 0..3). */
    fun setPowerControl(vrh: Int, bt: Int) {
        require(vrh in 3..63 && bt in 0..3) { "power control values out of range" }
        command(CMD_PWCTR1, vrh)
        command(CMD_PWCTR2, 0x10 or bt)
    }

    /** VCOMH = 2.700 V + 0.025 V * vmh (0..127), VCOML = -2.500 V + 0.025 V * vml (0..100). */
    fun setVcom(vmh: Int, vml: Int) {
        require(vmh in 0..127 && vml in 0..100) { "VCOM values out of range" }
        command(CMD_VMCTR1, vmh, vml)
    }

    /** Shift VCOMH and VCOML by -63..63 steps of 25 mV. */
    fun setVcomOffset(offset: Int) {
        require(offset in -63..63) { "VCOM offset must be -63..63" }
        command(CMD_VMCTR2, 0x80 or (offset + 64))
    }

    /** Load the positive and negative gamma curves, 15 bytes each. */
    fun setGammaTable(positive: ByteArray, negative: ByteArray) {
        require(positive.size == 15 && negative.size == 15) { "gamma tables have 15 bytes" }
        connection.sendCommand(CMD_PGAMCTRL, positive.copyOf())
        connection.sendCommand(CMD_NGAMCTRL, negative.copyOf())
    }
}
