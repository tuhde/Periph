package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * GC9A01 colour TFT controller — full driver.
 *
 * Adds the generic operations of [MipiTftFullOps] and the GC9A01 brightness,
 * dot inversion, voltage and gamma settings. `setGammaCurve` is not supported.
 * Arguments out of range throw [IllegalArgumentException]. Parameters as in [Gc9a01Minimal].
 */
class Gc9a01Full(
    connection: DisplayConn,
    rotation: Int = 0,
    mirrorX: Boolean = true,
    invert: Boolean = true,
    bgr: Boolean = true,
) : Gc9a01Minimal(connection, rotation, mirrorX, invert, bgr), MipiTftFullOps {

    override val tft: MipiTftMinimal
        get() = this

    private companion object {
        const val CMD_WRDISBV = 0x51
        const val CMD_WRCTRLD = 0x53
        const val CMD_PWCTR2 = 0xC3
        const val CMD_PWCTR3 = 0xC4
        const val CMD_PWCTR4 = 0xC9
        const val CMD_INVCTR = 0xE8
        const val CMD_GAMMA1 = 0xF0
        const val CMD_GAMMA2 = 0xF1
        const val CMD_GAMMA3 = 0xF2
        const val CMD_GAMMA4 = 0xF3
    }

    /** Display brightness 0..255 on the LEDPWM pin, with brightness control enabled. */
    fun setBrightness(value: Int) {
        require(value in 0..255) { "brightness must be 0..255" }
        command(CMD_WRDISBV, value)
        command(CMD_WRCTRLD, 0x24)
    }

    /**
     * Panel drive inversion: [dots] 0 column inversion, or 1, 2, 4 or 8 dot inversion.
     * This is not the picture inversion of `setInversion`.
     */
    fun setDotInversion(dots: Int) {
        val dinv = listOf(0, 1, 2, 4, 8).indexOf(dots)
        require(dinv >= 0) { "dots must be 0, 1, 2, 4 or 8" }
        command(CMD_INVCTR, (dinv shl 4) or 0x04)
    }

    /** Grayscale reference voltages: [vreg1a] and [vreg1b] 0..127, [vrh] 0..63. */
    fun setPowerControl(vreg1a: Int, vreg1b: Int, vrh: Int) {
        require(vreg1a in 0..127 && vreg1b in 0..127 && vrh in 0..63) { "power control values out of range" }
        command(CMD_PWCTR2, vreg1a)
        command(CMD_PWCTR3, vreg1b)
        command(CMD_PWCTR4, vrh)
    }

    /** Load the positive (SET_GAMMA3/4) and negative (SET_GAMMA1/2) gamma curves, 12 bytes each. */
    fun setGammaTable(positive: ByteArray, negative: ByteArray) {
        require(positive.size == 12 && negative.size == 12) { "gamma tables have 12 bytes" }
        connection.sendCommand(CMD_GAMMA3, positive.copyOfRange(0, 6))
        connection.sendCommand(CMD_GAMMA4, positive.copyOfRange(6, 12))
        connection.sendCommand(CMD_GAMMA1, negative.copyOfRange(0, 6))
        connection.sendCommand(CMD_GAMMA2, negative.copyOfRange(6, 12))
    }

    /** Not supported: the GC9A01 has no predefined gamma curves; always throws. */
    override fun setGammaCurve(curve: Int) {
        throw IllegalArgumentException("the GC9A01 has no gamma curves; use setGammaTable")
    }
}
