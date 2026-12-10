package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * SSD1309 128 x 64 OLED controller-driver — minimal driver (I2C).
 *
 * A thin subclass of [SSD1306Minimal]: command-compatible, so framebuffer, drawing and transport are inherited. The
 * SSD1309 has no charge pump: the panel supply VCC (7..16 V) comes from the board, `0x8D` is never sent and
 * [externalVcc] must be true. The initialization writes the SSD1309 reset values (oscillator `0x70`, VCOMH `0x34`).
 *
 * @param bus transport (use the public constructor with a [Connection])
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 16..64
 * @param externalVcc must be true (the chip has no charge pump)
 * @throws IllegalArgumentException if an argument is out of range or [externalVcc] is false
 */
open class SSD1309Minimal protected constructor(
    bus: MonoOledBus,
    width: Int,
    height: Int,
    externalVcc: Boolean,
) : SSD1306Minimal(bus, width, height, requireExternal(externalVcc), PROFILE_1309) {

    /** Construct on an I2C connection at 0x3C or 0x3D and run the initialisation sequence (about 100 ms). */
    constructor(
        connection: Connection,
        width: Int = 128,
        height: Int = HEIGHT,
        externalVcc: Boolean = true,
    ) : this(MonoOledI2cBus(connection), width, height, externalVcc)

    companion object {
        /** The SSD1309 initialization profile: no charge pump, oscillator 0x70, VCOMH 0x34. */
        @JvmField
        val PROFILE_1309 = Profile(-1, -1, 0x70, 0x22, 0x34, 0)

        @JvmStatic
        fun requireExternal(externalVcc: Boolean): Boolean {
            require(externalVcc) { "the SSD1309 has no charge pump: externalVcc must be true" }
            return true
        }
    }
}
