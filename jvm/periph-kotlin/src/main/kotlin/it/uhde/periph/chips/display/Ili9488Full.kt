package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * ILI9488 colour TFT controller — full driver.
 *
 * Adds the generic operations of [MipiTftFullOps] and the ILI9488 brightness,
 * frame rate, inversion, voltage and gamma settings; setGammaCurve is not supported. Arguments out of
 * range throw [IllegalArgumentException]. Parameters as in [Ili9488Minimal].
 */
class Ili9488Full(
    connection: DisplayConn,
    rotation: Int = 0,
    mirrorX: Boolean = true,
    invert: Boolean = false,
    bgr: Boolean = true,
) : Ili9488Minimal(connection, rotation, mirrorX, invert, bgr), MipiTftFullOps {

    override val tft: MipiTftMinimal
        get() = this

    private companion object {
        const val CMD_WRDISBV = 0x51
        const val CMD_WRCTRLD = 0x53
        const val CMD_WRCABC = 0x55
        const val CMD_FRMCTR1 = 0xB1
        const val CMD_INVTR = 0xB4
        const val CMD_PWCTRL1 = 0xC0
        const val CMD_PWCTRL2 = 0xC1
        const val CMD_VMCTRL = 0xC5
        const val CMD_PGAMCTRL = 0xE0
        const val CMD_NGAMCTRL = 0xE1
    }

    /** Not supported: the ILI9488 has no predefined gamma curves; always throws. */
    override fun setGammaCurve(curve: Int) {
        throw IllegalArgumentException("the ILI9488 has no gamma curves; use setGammaTable")
    }

    /** Display brightness 0..255 on the PWM output, with brightness control enabled. */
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

    /**
     * Frame rate in normal mode: frs 0..15, diva 0..3, rtna 16..31.
     * The defaults are the initialisation rate of 60.76 Hz.
     */
    fun setFrameRate(frs: Int = 10, diva: Int = 0, rtna: Int = 17) {
        require(frs in 0..15 && diva in 0..3 && rtna in 16..31) { "frame rate values out of range" }
        command(CMD_FRMCTR1, (frs shl 4) or diva, rtna)
    }

    /** Panel drive inversion: 0 column, 1 or 2 dot. Not the picture inversion of `setInversion`. */
    fun setDotInversion(dots: Int) {
        require(dots in 0..2) { "dots must be 0..2" }
        command(CMD_INVTR, dots)
    }

    /** Gamma reference voltages vrh1 and vrh2 (1..31) and step-up factor setting bt (0, 1, 3..7). */
    fun setPowerControl(vrh1: Int, vrh2: Int, bt: Int) {
        require(vrh1 in 1..31 && vrh2 in 1..31) { "vrh1 and vrh2 must be 1..31" }
        require(bt in 0..7 && bt != 2) { "bt must be 0, 1 or 3..7" }
        command(CMD_PWCTRL1, vrh1, vrh2)
        command(CMD_PWCTRL2, 0x40 or bt)
    }

    /** VCOM = -2 V + 0.015625 V * vcm (0..128). */
    fun setVcom(vcm: Int) {
        require(vcm in 0..128) { "vcm must be 0..128" }
        command(CMD_VMCTRL, 0x00, vcm, 0x80)
    }

    /** Load the positive and negative gamma curves, 15 bytes each. */
    fun setGammaTable(positive: ByteArray, negative: ByteArray) {
        require(positive.size == 15 && negative.size == 15) { "gamma tables have 15 bytes" }
        connection.sendCommand(CMD_PGAMCTRL, positive.copyOf())
        connection.sendCommand(CMD_NGAMCTRL, negative.copyOf())
    }
}
