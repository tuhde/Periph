package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import it.uhde.periph.connection.PixelFormat

/**
 * ST7735 colour TFT controller (up to 132 x 162, 4-wire SPI) — minimal driver.
 *
 * Drawing goes straight to display RAM, there is no framebuffer. The connection
 * is a [DisplayConn] with no BUSY pin. See `specs/display/st7735.md`.
 *
 * @param connection display connection (no BUSY pin)
 * @param panel panel preset
 * @param rotation 0..3 clockwise quarter turns
 * @param width panel columns in rotation 0; 0 takes the preset's
 * @param height panel rows in rotation 0; 0 takes the preset's
 * @param xOffset RAM column of the first visible pixel; -1 takes the preset's, or centres a custom size
 * @param yOffset RAM row of the first visible pixel; -1 as for [xOffset]
 * @param invert display inversion; `null` takes the preset's
 * @param bgr BGR colour filter; `null` takes the preset's
 * @throws java.io.IOException if the bus fails
 * @throws IllegalArgumentException if the panel does not fit the controller RAM or rotation is not 0..3
 */
open class St7735Minimal(
    connection: DisplayConn,
    panel: Panel = Panel.GREEN_128X160,
    rotation: Int = 0,
    width: Int = 0,
    height: Int = 0,
    xOffset: Int = -1,
    yOffset: Int = -1,
    invert: Boolean? = null,
    bgr: Boolean? = null,
) : MipiTftMinimal(
    connection,
    MipiTftConfig(panel.ramWidth, panel.ramHeight, PixelFormat.RGB565, 0x55, 120, 120, 120, 120),
    panel.width(width),
    panel.height(height),
    if (xOffset != -1) xOffset else panel.defaultX(width, height),
    if (yOffset != -1) yOffset else panel.defaultY(width, height),
    rotation,
    invert ?: panel.invert,
    bgr ?: panel.bgr,
) {

    /** Panel preset of a module: size, controller RAM, offsets, colour order, inversion. */
    enum class Panel(
        val width: Int,
        val height: Int,
        val ramWidth: Int,
        val ramHeight: Int,
        val xOffset: Int,
        val yOffset: Int,
        val bgr: Boolean,
        val invert: Boolean,
    ) {
        /** 1.8" green tab (default). */
        GREEN_128X160(128, 160, 132, 162, 2, 1, true, false),
        /** 1.8" red tab. */
        RED_128X160(128, 160, 128, 160, 0, 0, true, false),
        /** 1.8" black tab. */
        BLACK_128X160(128, 160, 128, 160, 0, 0, false, false),
        /** 1.44" green tab. */
        GREEN_128X128(128, 128, 132, 132, 2, 1, true, false),
        /** older 0.96" module. */
        MINI_80X160(80, 160, 128, 160, 24, 0, false, false),
        /** 0.96" IPS module. */
        MINI_80X160_IPS(80, 160, 132, 162, 26, 1, true, true);

        internal fun width(custom: Int) = if (custom == 0) width else custom

        internal fun height(custom: Int) = if (custom == 0) height else custom

        private fun isPresetSize(w: Int, h: Int) = width(w) == width && height(h) == height

        internal fun defaultX(w: Int, h: Int) = if (isPresetSize(w, h)) xOffset else (ramWidth - width(w)) / 2

        internal fun defaultY(w: Int, h: Int) = if (isPresetSize(w, h)) yOffset else (ramHeight - height(h)) / 2
    }

    override fun initExtra() {
        for (step in INIT) {
            command(step[0], *step.copyOfRange(1, step.size))
        }
    }

    private companion object {
        /** Vendor initialisation: command followed by its parameters. */
        val INIT = arrayOf(
            intArrayOf(0xB1, 0x01, 0x2C, 0x2D),
            intArrayOf(0xB2, 0x01, 0x2C, 0x2D),
            intArrayOf(0xB3, 0x01, 0x2C, 0x2D, 0x01, 0x2C, 0x2D),
            intArrayOf(0xB4, 0x07),
            intArrayOf(0xC0, 0xA2, 0x02, 0x84),
            intArrayOf(0xC1, 0xC5),
            intArrayOf(0xC2, 0x0A, 0x00),
            intArrayOf(0xC3, 0x8A, 0x2A),
            intArrayOf(0xC4, 0x8A, 0xEE),
            intArrayOf(0xC5, 0x0E),
            intArrayOf(0xE0, 0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D, 0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10),
            intArrayOf(0xE1, 0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D, 0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10),
        )
    }
}
