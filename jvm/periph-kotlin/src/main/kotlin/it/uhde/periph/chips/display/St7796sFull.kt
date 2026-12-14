package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * ST7796S colour TFT controller — full driver.
 *
 * Adds the generic operations of [MipiTftFullOps] and the ST7796S brightness,
 * frame rate, inversion, voltage and gamma settings; setGammaCurve is not supported. Arguments out of
 * range throw [IllegalArgumentException]. Parameters as in [St7796sMinimal].
 */
class St7796sFull(
    connection: DisplayConn,
    rotation: Int = 0,
    mirrorX: Boolean = true,
    invert: Boolean = false,
    bgr: Boolean = true,
) : St7796sMinimal(connection, rotation, mirrorX, invert, bgr), MipiTftFullOps {

    override val tft: MipiTftMinimal
        get() = this

    private companion object {
        const val CMD_WRDISBV = 0x51
        const val CMD_WRCTRLD = 0x53
        const val CMD_WRCABC = 0x55
        const val CMD_FRMCTR1 = 0xB1
        const val CMD_DIC = 0xB4
        const val CMD_PWR1 = 0xC0
        const val CMD_PWR2 = 0xC1
        const val CMD_VCMPCTL = 0xC5
        const val CMD_VCMOFFSET = 0xC6
        const val CMD_PGC = 0xE0
        const val CMD_NGC = 0xE1
    }

    private fun sendProtected(cmd: Int, vararg params: Int) {
        unlockCommandSet()
        command(cmd, *params)
        lockCommandSet()
    }

    /** Not supported: the ST7796S has no predefined gamma curves; always throws. */
    override fun setGammaCurve(curve: Int) {
        throw IllegalArgumentException("the ST7796S has no gamma curves; use setGammaTable")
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
     * Frame rate in normal mode: 10 MHz / ((168 + rtna + 32 * (15 - frs)) * 484) / 2^diva,
     * frs 0..15, rtna 0..31, diva 0..3. The defaults give 60 Hz.
     */
    fun setFrameRate(frs: Int = 10, rtna: Int = 16, diva: Int = 0) {
        require(frs in 0..15 && rtna in 0..31 && diva in 0..3) { "frame rate values out of range" }
        sendProtected(CMD_FRMCTR1, (frs shl 4) or diva, rtna)
    }

    /** Panel drive inversion: 0 column, 1 or 2 dot. Not the picture inversion of `setInversion`. */
    fun setDotInversion(dots: Int) {
        require(dots in 0..2) { "dots must be 0..2" }
        sendProtected(CMD_DIC, dots)
    }

    /** Grayscale reference voltage, vrh 0..39: VAP = 3.55 V + 0.05 V * vrh + VCOM. */
    fun setPowerControl(vrh: Int) {
        require(vrh in 0..39) { "vrh must be 0..39" }
        sendProtected(CMD_PWR2, vrh)
    }

    /** Gate driver voltage steps, vghs and vgls 0..7. */
    fun setGateVoltages(vghs: Int, vgls: Int) {
        require(vghs in 0..7 && vgls in 0..7) { "gate voltage steps must be 0..7" }
        sendProtected(CMD_PWR1, 0x80, (vghs shl 4) or vgls)
    }

    /** VCOM = 0.300 V + 0.025 V * vcmp (0..63). */
    fun setVcom(vcmp: Int) {
        require(vcmp in 0..63) { "vcmp must be 0..63" }
        sendProtected(CMD_VCMPCTL, vcmp)
    }

    /** Shift VCOM by -32..31 steps of 25 mV, replacing the stored NV value. */
    fun setVcomOffset(offset: Int) {
        require(offset in -32..31) { "VCOM offset must be -32..31" }
        sendProtected(CMD_VCMOFFSET, 0x80 or (offset and 0x3F))
    }

    /** Load the positive and negative gamma curves, 14 bytes each. */
    fun setGammaTable(positive: ByteArray, negative: ByteArray) {
        require(positive.size == 14 && negative.size == 14) { "gamma tables have 14 bytes" }
        unlockCommandSet()
        connection.sendCommand(CMD_PGC, positive.copyOf())
        connection.sendCommand(CMD_NGC, negative.copyOf())
        lockCommandSet()
    }
}
