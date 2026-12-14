package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import it.uhde.periph.connection.PixelFormat

/**
 * ILI9488 colour TFT controller (320 x 480, 4-wire SPI) — minimal driver.
 *
 * Drawing goes straight to display RAM, there is no framebuffer. Over SPI the chip only takes 18-bit pixels: the API
 * stays RGB565 and the display connection converts to three bytes per pixel. The connection
 * is a [DisplayConn] with no BUSY pin. See `specs/display/ili9488.md`.
 *
 * @param connection display connection (no BUSY pin)
 * @param rotation 0..3 clockwise quarter turns
 * @param mirrorX flip the column direction (true for the common modules)
 * @param invert display inversion (true for IPS modules)
 * @param bgr panel colour filter is blue-green-red
 * @throws IllegalArgumentException if rotation is not 0..3
 */
open class Ili9488Minimal(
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
        private val CONFIG = MipiTftConfig(WIDTH, HEIGHT, PixelFormat.RGB666, 0x66, 120, 120, 120, 120)
    }

    override fun initExtra() {
        // Panel, power and gamma values, in the order of the spec.
        command(0xE0, 0x00, 0x03, 0x09, 0x08, 0x16, 0x0A, 0x3F, 0x78, 0x4C, 0x09, 0x0A, 0x08, 0x16, 0x1A, 0x0F) // PGAMCTRL
        command(0xE1, 0x00, 0x16, 0x19, 0x03, 0x0F, 0x05, 0x32, 0x45, 0x46, 0x04, 0x0E, 0x0D, 0x35, 0x37, 0x0F) // NGAMCTRL
        command(0xC0, 0x17, 0x15) // PWCTRL1
        command(0xC1, 0x41) // PWCTRL2
        command(0xC5, 0x00, 0x12, 0x80) // VMCTRL
        command(0xB0, 0x00) // IFMODE
        command(0xB1, 0xA0) // FRMCTR1
        command(0xB4, 0x02) // INVTR
        command(0xB6, 0x02, 0x02, 0x3B) // DISCTRL
        command(0xB7, 0xC6) // ETMOD
        command(0xF7, 0xA9, 0x51, 0x2C, 0x82) // adjust control 3
    }
}
