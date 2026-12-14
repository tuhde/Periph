package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import it.uhde.periph.connection.PixelFormat

/**
 * ST7796S colour TFT controller (320 x 480, 4-wire SPI) — minimal driver.
 *
 * Drawing goes straight to display RAM, there is no framebuffer. The connection
 * is a [DisplayConn] with no BUSY pin. See `specs/display/st7796s.md`.
 *
 * @param connection display connection (no BUSY pin)
 * @param rotation 0..3 clockwise quarter turns
 * @param mirrorX flip the column direction (true for the common modules)
 * @param invert display inversion (true for IPS modules)
 * @param bgr panel colour filter is blue-green-red
 * @throws IllegalArgumentException if rotation is not 0..3
 */
open class St7796sMinimal(
    connection: DisplayConn,
    rotation: Int = 0,
    mirrorX: Boolean = true,
    invert: Boolean = false,
    bgr: Boolean = true,
) : MipiTftMinimal(connection, CONFIG, WIDTH, HEIGHT, 0, 0, rotation, invert, bgr, mirrorX) {

    companion object {
        /** Panel columns in rotation 0. */
        const val WIDTH = 320

        /** Panel rows in rotation 0. */
        const val HEIGHT = 480

        // SLPOUT may not follow SLPIN sooner than 120 ms.
        private val CONFIG = MipiTftConfig(WIDTH, HEIGHT, PixelFormat.RGB565, 0x55, 120, 120, 120, 120)
    }

    override fun initExtra() {
        // Panel, power and gamma values, in the order of the spec.
        unlockCommandSet()
        command(0xB4, 0x01) // DIC
        command(0xB6, 0x80, 0x02, 0x3B) // DFC
        command(0xE8, 0x40, 0x8A, 0x00, 0x00, 0x29, 0x19, 0xA5, 0x33) // DOCA
        command(0xC1, 0x06) // PWR2
        command(0xC2, 0xA7) // PWR3
        command(0xC5, 0x18) // VCMPCTL
        command(0xE0, 0xF0, 0x09, 0x0B, 0x06, 0x04, 0x15, 0x2F, 0x54, 0x42, 0x3C, 0x17, 0x14, 0x18, 0x1B) // PGC
        command(0xE1, 0xE0, 0x09, 0x0B, 0x06, 0x04, 0x03, 0x2B, 0x43, 0x42, 0x3B, 0x16, 0x14, 0x17, 0x1B) // NGC
        lockCommandSet()
    }

    /** Unlock the commands from 0xB0 upwards (CSCON). */
    internal fun unlockCommandSet() {
        command(0xF0, 0xC3)
        command(0xF0, 0x96)
    }

    /** Lock the commands from 0xB0 upwards again. */
    internal fun lockCommandSet() {
        command(0xF0, 0x3C)
        command(0xF0, 0x69)
    }
}
