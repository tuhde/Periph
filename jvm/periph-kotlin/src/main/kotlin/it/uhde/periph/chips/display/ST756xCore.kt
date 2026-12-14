package it.uhde.periph.chips.display

import java.io.IOException

/** Chip of the ST7565 command set family; selects the few points where they differ. */
internal enum class ST756xVariant { ST7565, ST7567, UC1701, NT7534 }

/**
 * Framebuffer, settings cache, column mapping and initialisation of the ST7565 command set family.
 *
 * Not used directly: it is the base of [ST7565Minimal], [UC1701Minimal] and [NT7534Minimal]. The methods the Full
 * drivers share are in [ST756xFullOps].
 */
abstract class ST756xCore internal constructor(
    internal val bus: MonoOledBus,
    internal val variant: ST756xVariant,
    internal val columns: Int,
    internal val rows: Int,
    internal val columnOffset: Int,
    bias: Int,
    ratioCode: Int,
    contrast: Int,
    booster: Int,
    internal val segReverse: Boolean,
    internal val comReverse: Boolean,
) {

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
        const val CMD_BOOSTER = 0xF8      // + level (ST7565 / ST7567)
        const val CMD_APC0 = 0xFA         // + TC shl 7 or 0x10 or WA (UC1701 only)

        internal fun checkBias(bias: Int) {
            require(bias == 7 || bias == 9) { "bias must be 7 or 9" }
        }

        internal fun checkContrast(value: Int) {
            require(value in 0..63) { "contrast must be 0..63" }
        }

        /** False if the ratio / contrast combination exceeds the UC1701 VLCD limit. */
        private fun driveOk(variant: ST756xVariant, ratioCode: Int, contrast: Int): Boolean {
            if (variant != ST756xVariant.UC1701) return true
            return contrast <= when (ratioCode) {
                5 -> 62
                6 -> 48
                7 -> 37
                else -> 63
            }
        }

        internal fun sleepMs(ms: Long) {
            try {
                Thread.sleep(ms)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("interrupted", e)
            }
        }
    }

    internal val pages: Int
    internal val canvas: MonoFramebuffer
    internal var biasValue: Int = bias
    internal var rr: Int = ratioCode
    internal var volume: Int = contrast
    internal var boosterBits: Int = booster
    internal var apc0: Int = 0x90
    internal var mx: Boolean = segReverse
    internal var my: Boolean = comReverse
    internal var scrollLine: Int = 0
    internal var inverted: Boolean = false
    internal var allPixelsOn: Boolean = false
    internal var displayOn: Boolean = false
    internal var sleeping: Boolean = false
    internal var power: Int = 0x07
    internal var nLineCount: Int = 0
    internal var highPowerMode: Boolean = false

    init {
        require(columns in 1..WIDTH) { "width must be 1..132" }
        require(rows in 8..HEIGHT && rows % 8 == 0) { "height must be a multiple of 8, 8..64" }
        require(columnOffset >= 0 && columnOffset + columns <= WIDTH) { "columnOffset + width must be at most 132" }
        checkBias(bias)
        checkContrast(contrast)
        require(ratioCode in 0..7) { "resistorRatio must be 0..7" }
        require(driveOk(variant, ratioCode, contrast)) { "contrast exceeds the VLCD limit of this resistor ratio" }
        pages = rows / 8
        canvas = MonoFramebuffer(columns, rows)
        initSequence()
    }

    /** @return the visible columns of the framebuffer */
    fun width(): Int = columns

    /** @return the rows of the framebuffer */
    fun height(): Int = rows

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

    internal fun command(vararg values: Int) {
        bus.writeCommands(ByteArray(values.size) { values[it].toByte() })
    }

    internal fun ramColumn(): Int = if (mx) WIDTH - columns - columnOffset else columnOffset

    internal fun writePage(page: Int, column: Int, data: ByteArray, off: Int, len: Int) {
        command(CMD_PAGE or page, CMD_COL_HI or (column shr 4), CMD_COL_LO or (column and 0x0F))
        bus.writeData(data, off, len)
    }

    internal fun showPage0(page: Int) {
        writePage(page, ramColumn(), canvas.data, page * columns, columns)
    }

    internal fun checkDrive(ratioCode: Int, contrast: Int) {
        require(driveOk(variant, ratioCode, contrast)) { "contrast exceeds the VLCD limit of this resistor ratio" }
    }

    /** Cache and send ratio code 0..7; rejected if the contrast exceeds the VLCD limit of the ratio. */
    internal fun applyRatioCode(ratioCode: Int) {
        require(ratioCode in 0..7) { "resistorRatio must be 0..7" }
        checkDrive(ratioCode, volume)
        rr = ratioCode
        command(CMD_RATIO or ratioCode)
    }

    /** The cached settings as one command stream, without display on/off and power control. */
    internal fun settings(): IntArray {
        val common = intArrayOf(
            CMD_BIAS or (if (biasValue == 7) 1 else 0),
            CMD_SEG or (if (mx) 1 else 0),
            CMD_COM or (if (my) 8 else 0),
            CMD_START_LINE or scrollLine,
            CMD_INVERT or (if (inverted) 1 else 0),
            CMD_ALL_ON or (if (allPixelsOn || sleeping) 1 else 0),
        )
        return common + when (variant) {
            ST756xVariant.ST7565, ST756xVariant.ST7567 -> intArrayOf(CMD_BOOSTER, boosterBits, CMD_RATIO or rr, CMD_VOLUME, volume)
            ST756xVariant.UC1701 -> intArrayOf(CMD_RATIO or rr, CMD_VOLUME, volume, CMD_APC0, apc0)
            ST756xVariant.NT7534 -> intArrayOf(CMD_RATIO or rr, CMD_VOLUME, volume)
        }
    }

    /** Reset, setup stream, power circuits, 100 ms, RAM clear, display on. */
    private fun initSequence() {
        if (bus.canRead()) {
            command(CMD_RESET)             // I2C: no reset line
        } else {
            bus.hardwareReset()
            sleepMs(if (variant == ST756xVariant.UC1701) 120 else 1)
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
