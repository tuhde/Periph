package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import kotlin.math.abs
import java.lang.Math.rint

/**
 * ST7565 132 x 65 monochrome dot-matrix LCD controller-driver — minimal driver (4-wire SPI).
 *
 * Drives a monochrome LCD (typically 128 x 64, e.g. EA DOGM128 or Mini12864) over SPI mode 0, up to 4 MHz at every
 * supply voltage, through a display connection (CS, D/C = A0, RES = RSTB, no BUSY). The chip cannot be read, so
 * initialisation cannot detect a missing display.
 *
 * All drawing goes into a framebuffer of `width * height / 8` bytes (page-major, bit 0 = top pixel of the page);
 * [show] sends it page by page. The LCD drive voltage is `V0 = ratio * (99 + contrast) / 162 * 2.1 V`; a blank or
 * solid black screen usually means that these two values or the bias do not suit the panel.
 *
 * The ST7567 is covered by [ST7567Minimal] (I2C) and [ST7567SpiMinimal] (SPI).
 *
 * @param bus transport (use the public constructor with a [DisplayConn])
 * @param st7567 true for the ST7567 booster levels
 * @param width visible columns, 1..132
 * @param height rows, a multiple of 8, 8..64
 * @param columnOffset first SEG output wired to the panel; columnOffset + width at most 132
 * @param bias LCD bias, 7 (1/7) or 9 (1/9)
 * @param regulationRatio voltage regulator resistor ratio, 3.0..6.5 in steps of 0.5
 * @param contrast electronic volume, 0..63
 * @param booster booster level, 4, 5 or 6
 * @param segReverse reverse the SEG direction
 * @param comReverse reverse the COM direction
 * @throws IllegalArgumentException if a setting is out of range
 * @throws IOException if a transfer fails
 */
open class ST7565Minimal protected constructor(
    bus: MonoOledBus,
    st7567: Boolean,
    width: Int,
    height: Int,
    columnOffset: Int,
    bias: Int,
    regulationRatio: Double,
    contrast: Int,
    booster: Int,
    segReverse: Boolean,
    comReverse: Boolean,
) : ST756xCore(
    bus, if (st7567) ST756xVariant.ST7567 else ST756xVariant.ST7565, width, height, columnOffset, bias,
    ratioCode(regulationRatio), contrast, boosterCode(booster, st7567), segReverse, comReverse,
) {

    /** Construct on a display connection (CS, D/C = A0, RES = RSTB) and initialise the panel (about 100 ms). */
    constructor(
        connection: DisplayConn,
        width: Int = 128,
        height: Int = HEIGHT,
        columnOffset: Int = 4,
        bias: Int = 9,
        regulationRatio: Double = 6.5,
        contrast: Int = 22,
        booster: Int = 4,
        segReverse: Boolean = false,
        comReverse: Boolean = true,
    ) : this(MonoOledSpiBus(connection, WIDTH), false, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse)

    companion object {
        const val WIDTH = ST756xCore.WIDTH
        const val HEIGHT = ST756xCore.HEIGHT
        /** RAM page of the icon line. */
        const val ICON_PAGE = ST756xCore.ICON_PAGE

        /** Convert a regulation ratio to RR. */
        @JvmStatic
        protected fun ratioCode(ratio: Double): Int {
            val steps = (ratio - 3.0) * 2
            require(ratio >= 3.0 && ratio <= 6.5 && abs(steps - rint(steps)) <= 0.001) {
                "regulationRatio must be 3.0..6.5 in steps of 0.5"
            }
            return rint(steps).toInt()
        }

        @JvmStatic
        protected fun boosterCode(level: Int, st7567: Boolean): Int = when {
            level == 4 -> 0x00
            level == 5 -> 0x01
            level == 6 && !st7567 -> 0x03
            else -> throw IllegalArgumentException(if (st7567) "booster must be 4 or 5" else "booster must be 4, 5 or 6")
        }
    }
}
