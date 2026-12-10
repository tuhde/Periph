package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * SSD1315 128 x 64 OLED controller-driver — minimal driver (I2C).
 *
 * A thin subclass of [SSD1306Minimal]: the chip is command-compatible with the SSD1306, so the framebuffer, drawing
 * and transport are inherited. The initialization differs in three places: a 20 ms wait (t0) before the reset
 * pulse, the pre-charge byte `0xD9 0x22` meaning 4 + 4 DCLK (units of 2 DCLK), and an optional internal IREF
 * (`0xAD`).
 *
 * @param bus transport (use the public constructor with a [Connection])
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 16..64
 * @param externalVcc true when the board supplies VCC (the charge pump stays off)
 * @param internalIref [IREF_EXTERNAL], [IREF_19_UA] or [IREF_30_UA]
 * @throws IllegalArgumentException if an argument is out of range
 */
open class SSD1315Minimal protected constructor(
    bus: MonoOledBus,
    width: Int,
    height: Int,
    externalVcc: Boolean,
    internalIref: Int,
) : SSD1306Minimal(bus, width, height, externalVcc, profile(internalIref)) {

    /** Construct on an I2C connection at 0x3C or 0x3D and run the initialisation sequence (about 120 ms). */
    constructor(
        connection: Connection,
        width: Int = 128,
        height: Int = HEIGHT,
        externalVcc: Boolean = false,
        internalIref: Int = IREF_EXTERNAL,
    ) : this(MonoOledI2cBus(connection), width, height, externalVcc, internalIref)

    companion object {
        /** Keep the external IREF resistor (reset state). */
        const val IREF_EXTERNAL = -1
        /** Internal IREF of 19 uA (ISEG max 150 uA). */
        const val IREF_19_UA = 0
        /** Internal IREF of 30 uA (ISEG max 240 uA). */
        const val IREF_30_UA = 1

        /** The SSD1315 initialization profile: 20 ms wait before the reset and the optional `0xAD` IREF selection. */
        @JvmStatic
        fun profile(internalIref: Int): Profile = when (internalIref) {
            IREF_EXTERNAL -> Profile(0x14, 0x10, 0x80, 0x22, 0x20, 20)
            IREF_19_UA -> Profile(0x14, 0x10, 0x80, 0x22, 0x20, 20, 0xAD, 0x10)
            IREF_30_UA -> Profile(0x14, 0x10, 0x80, 0x22, 0x20, 20, 0xAD, 0x30)
            else -> throw IllegalArgumentException("internalIref must be IREF_EXTERNAL, IREF_19_UA or IREF_30_UA")
        }
    }
}
