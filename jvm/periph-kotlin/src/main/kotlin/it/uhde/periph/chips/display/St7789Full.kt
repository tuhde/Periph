package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * ST7789 colour TFT controller — full driver.
 *
 * Adds the generic operations of [MipiTftFullOps] and the ST7789 brightness,
 * frame rate, voltage and gamma settings. Arguments out of range throw
 * [IllegalArgumentException]. Constructor parameters as [St7789Minimal].
 */
class St7789Full(
    connection: DisplayConn,
    width: Int = WIDTH,
    height: Int = HEIGHT,
    xOffset: Int = -1,
    yOffset: Int = -1,
    rotation: Int = 0,
    invert: Boolean = true,
    bgr: Boolean = false,
) : St7789Minimal(connection, width, height, xOffset, yOffset, rotation, invert, bgr), MipiTftFullOps {

    override val tft: MipiTftMinimal
        get() = this

    private companion object {
        const val CMD_WRDISBV = 0x51
        const val CMD_WRCTRLD = 0x53
        const val CMD_WRCACE = 0x55
        const val CMD_PORCTRL = 0xB2
        const val CMD_GCTRL = 0xB7
        const val CMD_VCOMS = 0xBB
        const val CMD_VDVVRHEN = 0xC2
        const val CMD_VRHS = 0xC3
        const val CMD_VDVS = 0xC4
        const val CMD_FRCTRL2 = 0xC6
        const val CMD_PWCTRL1 = 0xD0
        const val CMD_PVGAMCTRL = 0xE0
        const val CMD_NVGAMCTRL = 0xE1
    }

    /** Display brightness 0..255 on the LEDPWM pin, with brightness control enabled. */
    fun setBrightness(value: Int) {
        require(value in 0..255) { "brightness must be 0..255" }
        command(CMD_WRDISBV, value)
        command(CMD_WRCTRLD, 0x24)
    }

    /**
     * Content-adaptive brightness ([mode] 0 off, 1 user interface, 2 still
     * picture, 3 moving image) and colour enhancement (0, 1 or 3; -1 leaves it disabled).
     */
    fun setContentAdaptive(mode: Int, enhancement: Int = -1) {
        require(mode in 0..3) { "mode must be 0..3" }
        require(enhancement in intArrayOf(-1, 0, 1, 3)) { "enhancement must be -1, 0, 1 or 3" }
        command(CMD_WRCACE, mode or (if (enhancement < 0) 0 else 0x80 or (enhancement shl 4)))
    }

    /**
     * Frame rate in normal mode: 10 MHz / ((320 + front + back) * (250 + 16 * rtn)),
     * [rtn] 0..31 (0 = 119 Hz, 15 = 60 Hz, 31 = 39 Hz at the default porches).
     */
    fun setFrameRate(rtn: Int, columnInversion: Boolean = false) {
        require(rtn in 0..31) { "rtn must be 0..31" }
        command(CMD_FRCTRL2, if (columnInversion) 0xE0 or rtn else rtn)
    }

    /** Back and front porch in lines, 1..127 each. */
    fun setPorch(back: Int, front: Int) {
        require(back in 1..127 && front in 1..127) { "porch must be 1..127" }
        command(CMD_PORCTRL, back, front, 0x00, 0x33, 0x33)
    }

    /** Gate high and low voltage codes, 0..7 each. */
    fun setGateVoltage(vgh: Int, vgl: Int) {
        require(vgh in 0..7 && vgl in 0..7) { "gate voltage codes must be 0..7" }
        command(CMD_GCTRL, (vgh shl 4) or vgl)
    }

    /** VCOM = 0.1 V + 0.025 V * code, code 0..63. */
    fun setVcom(code: Int) {
        require(code in 0..63) { "VCOM code must be 0..63" }
        command(CMD_VCOMS, code)
    }

    /** Grayscale voltage level VRH from the register, code 0..39. */
    fun setVrh(code: Int) {
        require(code in 0..39) { "VRH code must be 0..39" }
        command(CMD_VDVVRHEN, 0x01, 0xFF)
        command(CMD_VRHS, code)
    }

    /** VDV = 0.025 V * (code - 32) from the register, code 0..63. */
    fun setVdv(code: Int) {
        require(code in 0..63) { "VDV code must be 0..63" }
        command(CMD_VDVVRHEN, 0x01, 0xFF)
        command(CMD_VDVS, code)
    }

    /** Analog supply levels: [avdd] 0..2, [avcl] 0..2, [vds] 0..3. */
    fun setPowerControl(avdd: Int, avcl: Int, vds: Int) {
        require(avdd in 0..2 && avcl in 0..2 && vds in 0..3) { "power control values out of range" }
        command(CMD_PWCTRL1, 0xA4, (avdd shl 6) or (avcl shl 4) or vds)
    }

    /** Load the positive and negative gamma curves (14 bytes each). */
    fun setGammaTable(positive: ByteArray, negative: ByteArray) {
        require(positive.size == 14 && negative.size == 14) { "gamma tables have 14 bytes" }
        connection.sendCommand(CMD_PVGAMCTRL, positive.copyOf())
        connection.sendCommand(CMD_NVGAMCTRL, negative.copyOf())
    }
}
