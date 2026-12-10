package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * SSD1312 128 x 64 OLED controller-driver — minimal driver (I2C).
 *
 * A thin subclass of [SSD1306Minimal]: framebuffer, drawing and transport are inherited. The initialization
 * differs: a 20 ms wait (t0) before the reset pulse, the charge pump byte `0x8D 0x12`, `0xD9 0x22` in units of
 * 2 DCLK and an optional internal IREF (`0xAD 0x50`). `show()` always uses page addressing.
 *
 * @param bus transport (use the public constructor with a [Connection])
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 16..64
 * @param externalVcc true when the board supplies VCC (the charge pump stays off)
 * @param internalIref true to select the internal IREF
 */
open class SSD1312Minimal protected constructor(
    bus: MonoOledBus,
    width: Int,
    height: Int,
    externalVcc: Boolean,
    internalIref: Boolean,
) : SSD1306Minimal(bus, width, height, externalVcc, profile(internalIref)) {

    /** Construct on an I2C connection at 0x3C or 0x3D and run the initialisation sequence (about 120 ms). */
    constructor(
        connection: Connection,
        width: Int = 128,
        height: Int = HEIGHT,
        externalVcc: Boolean = false,
        internalIref: Boolean = false,
    ) : this(MonoOledI2cBus(connection), width, height, externalVcc, internalIref)

    companion object {
        /** The SSD1312 initialization profile: pump byte 0x12, 20 ms wait before the reset, optional IREF. */
        @JvmStatic
        fun profile(internalIref: Boolean): Profile =
            if (internalIref) Profile(0x12, 0x10, 0x80, 0x22, 0x20, 20, 0xAD, 0x50)
            else Profile(0x12, 0x10, 0x80, 0x22, 0x20, 20)
    }
}
