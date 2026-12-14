package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException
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
    protected val bus: MonoOledBus,
    protected val st7567: Boolean,
    protected val width: Int,
    protected val height: Int,
    protected val columnOffset: Int,
    bias: Int,
    regulationRatio: Double,
    contrast: Int,
    booster: Int,
    protected val segReverse: Boolean,
    protected val comReverse: Boolean,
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
        const val WIDTH = 132
        const val HEIGHT = 64
        /** RAM page of the icon line. */
        const val ICON_PAGE = 8

        const val CMD_COL_LO = 0x00       // | column[3:0]
        const val CMD_COL_HI = 0x10       // | column[7:4]
        const val CMD_RATIO = 0x20        // | RR
        const val CMD_POWER = 0x28        // | booster << 2 | regulator << 1 | follower
        const val CMD_START_LINE = 0x40   // | line
        const val CMD_VOLUME = 0x81       // + EV
        const val CMD_SEG = 0xA0          // | reversed
        const val CMD_BIAS = 0xA2         // | (1 for 1/7)
        const val CMD_ALL_ON = 0xA4       // | on
        const val CMD_INVERT = 0xA6       // | on
        const val CMD_DISPLAY = 0xAE      // | on
        const val CMD_PAGE = 0xB0         // | page
        const val CMD_COM = 0xC0          // | (reversed << 3)
        const val CMD_RESET = 0xE2
        const val CMD_BOOSTER = 0xF8      // + level

        @JvmStatic
        protected fun checkBias(bias: Int) {
            require(bias == 7 || bias == 9) { "bias must be 7 or 9" }
        }

        @JvmStatic
        protected fun checkContrast(value: Int) {
            require(value in 0..63) { "contrast must be 0..63" }
        }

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

        @JvmStatic
        protected fun sleepMs(ms: Long) {
            try {
                Thread.sleep(ms)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("interrupted", e)
            }
        }
    }

    protected val pages: Int
    protected val canvas: MonoFramebuffer
    protected var biasValue: Int = bias
    protected var rr: Int = 0
    protected var volume: Int = contrast
    protected var boosterBits: Int = 0
    protected var mx: Boolean = segReverse
    protected var my: Boolean = comReverse
    protected var scrollLine: Int = 0
    protected var inverted: Boolean = false
    protected var allPixelsOn: Boolean = false
    protected var displayOn: Boolean = false
    protected var sleeping: Boolean = false
    protected var power: Int = 0x07
    protected var nLineCount: Int = 0
    protected var highPowerMode: Boolean = false

    init {
        require(width in 1..WIDTH) { "width must be 1..132" }
        require(height in 8..HEIGHT && height % 8 == 0) { "height must be a multiple of 8, 8..64" }
        require(columnOffset >= 0 && columnOffset + width <= WIDTH) { "columnOffset + width must be at most 132" }
        checkBias(bias)
        checkContrast(contrast)
        rr = ratioCode(regulationRatio)
        boosterBits = boosterCode(booster, st7567)
        pages = height / 8
        canvas = MonoFramebuffer(width, height)
        initSequence()
    }

    /** @return the visible columns of the framebuffer */
    fun width(): Int = width

    /** @return the rows of the framebuffer */
    fun height(): Int = height

    /** Zero the framebuffer. Call [show] to update the panel. */
    fun clear() {
        canvas.clear()
    }

    /**
     * Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *
     * @param x column, 0 .. width - 1
     * @param y row, 0 .. height - 1
     * @param on true to set the pixel, false to clear it
     */
    fun setPixel(x: Int, y: Int, on: Boolean = true) {
        canvas.setPixel(x, y, on)
    }

    /**
     * Write the whole framebuffer to the display RAM (page + column command, then `width` data bytes per page).
     *
     * @throws IOException if a transfer fails
     */
    fun show() {
        for (page in 0 until pages) showPage0(page)
    }

    // ---- internals ------------------------------------------------------------------------

    protected fun command(vararg values: Int) {
        bus.writeCommands(ByteArray(values.size) { values[it].toByte() })
    }

    protected fun ramColumn(): Int = if (mx) WIDTH - width - columnOffset else columnOffset

    protected fun writePage(page: Int, column: Int, data: ByteArray, off: Int, len: Int) {
        command(CMD_PAGE or page, CMD_COL_HI or (column shr 4), CMD_COL_LO or (column and 0x0F))
        bus.writeData(data, off, len)
    }

    protected fun showPage0(page: Int) {
        writePage(page, ramColumn(), canvas.data, page * width, width)
    }

    /** The cached settings as one command stream, without display on/off and power control. */
    protected fun settings(): IntArray = intArrayOf(
        CMD_BIAS or (if (biasValue == 7) 1 else 0),
        CMD_SEG or (if (mx) 1 else 0),
        CMD_COM or (if (my) 8 else 0),
        CMD_START_LINE or scrollLine,
        CMD_INVERT or (if (inverted) 1 else 0),
        CMD_ALL_ON or (if (allPixelsOn || sleeping) 1 else 0),
        CMD_BOOSTER, boosterBits,
        CMD_RATIO or rr,
        CMD_VOLUME, volume,
    )

    /** Reset, setup stream, power circuits, 100 ms, RAM clear, display on. */
    private fun initSequence() {
        if (bus.canRead()) {
            command(CMD_RESET)             // I2C: no reset line
        } else {
            bus.hardwareReset()
            sleepMs(1)
        }
        command(CMD_DISPLAY, *settings())
        command(CMD_POWER or 0x04, CMD_POWER or 0x06, CMD_POWER or 0x07)
        sleepMs(100)
        val blank = ByteArray(WIDTH)
        for (page in 0..ICON_PAGE) writePage(page, 0, blank, 0, WIDTH)
        displayOn = true
        command(CMD_DISPLAY or 1)
    }
}
