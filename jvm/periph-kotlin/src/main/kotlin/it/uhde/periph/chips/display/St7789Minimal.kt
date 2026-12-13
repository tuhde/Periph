package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import it.uhde.periph.connection.PixelFormat

/**
 * ST7789 colour TFT controller (up to 240 x 320, 4-wire SPI) — minimal driver.
 *
 * Drawing goes straight to display RAM, there is no framebuffer. The connection
 * is a [DisplayConn] with no BUSY pin. See `specs/display/st7789.md`.
 *
 * @param connection display connection (no BUSY pin)
 * @param width panel columns in rotation 0
 * @param height panel rows in rotation 0
 * @param xOffset RAM column of the first visible pixel; -1 centres the panel
 * @param yOffset RAM row of the first visible pixel; -1 centres the panel (0 for 240 x 240)
 * @param rotation 0..3 clockwise quarter turns
 * @param invert display inversion (true for the common IPS modules)
 * @param bgr panel colour filter is blue-green-red
 * @throws java.io.IOException if the bus fails
 * @throws IllegalArgumentException if the panel does not fit into 240 x 320 or rotation is not 0..3
 */
open class St7789Minimal(
    connection: DisplayConn,
    width: Int = WIDTH,
    height: Int = HEIGHT,
    xOffset: Int = -1,
    yOffset: Int = -1,
    rotation: Int = 0,
    invert: Boolean = true,
    bgr: Boolean = false,
) : MipiTftMinimal(
    connection,
    CONFIG,
    width,
    height,
    if (xOffset == -1) (WIDTH - width) / 2 else xOffset,
    if (yOffset == -1) (if (width == 240 && height == 240) 0 else (HEIGHT - height) / 2) else yOffset,
    rotation,
    invert,
    bgr,
) {

    companion object {
        /** Controller RAM columns, and the default panel width. */
        const val WIDTH = 240

        /** Controller RAM rows, and the default panel height. */
        const val HEIGHT = 320

        private val CONFIG = MipiTftConfig(WIDTH, HEIGHT, PixelFormat.RGB565, 0x55, 120, 120, 120, 5)
    }
}
