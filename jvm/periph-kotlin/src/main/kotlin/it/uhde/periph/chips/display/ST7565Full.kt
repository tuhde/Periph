package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * ST7565 LCD controller-driver — full driver (4-wire SPI).
 *
 * Extends [ST7565Minimal] with drawing primitives, the icon line, contrast and drive settings, power control, sleep,
 * invert, all-on test, flip, hardware scroll, periodic refresh and raw commands. Every setting sent is cached,
 * because nothing can be read back.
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
open class ST7565Full protected constructor(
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
) : ST7565Minimal(bus, st7567, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse) {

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
    ) : this(MonoOledSpiBus(connection, ST7565Minimal.WIDTH), false, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse)

    /** Return a framebuffer pixel; out-of-range coordinates read as false. */
    fun getPixel(x: Int, y: Int): Boolean = canvas.getPixel(x, y)

    /** Set (or clear) the whole framebuffer. */
    fun fill(on: Boolean) {
        canvas.fill(on)
    }

    /** Draw a Bresenham line into the framebuffer. */
    fun drawLine(x0: Int, y0: Int, x1: Int, y1: Int, on: Boolean) {
        canvas.drawLine(x0, y0, x1, y1, on)
    }

    /** Draw a rectangle outline or a filled rectangle into the framebuffer. */
    fun drawRect(x: Int, y: Int, w: Int, h: Int, on: Boolean, fill: Boolean) {
        canvas.drawRect(x, y, w, h, on, fill)
    }

    /**
     * Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer, page row by page row.
     *
     * @throws IllegalArgumentException if y is not a multiple of 8 or heightPages is 0
     */
    fun blit(x: Int, y: Int, columns: ByteArray, heightPages: Int) {
        canvas.blit(x, y, columns, heightPages)
    }

    /**
     * Write one framebuffer page to the display RAM (cheaper partial update); out-of-range pages are ignored.
     *
     * @throws IOException if a transfer fails
     */
    fun showPage(page: Int) {
        if (page in 0 until pages) showPage0(page)
    }

    /**
     * Write the icon line (RAM page 8) at the same column mapping as [show]; bit 0 of each byte is used.
     *
     * @param columns `width` bytes
     * @throws IllegalArgumentException if columns does not hold width bytes
     * @throws IOException if a transfer fails
     */
    fun writeIcons(columns: ByteArray) {
        require(columns.size == width) { "writeIcons expects width bytes" }
        val line = ByteArray(width) { (columns[it].toInt() and 0x01).toByte() }
        writePage(ST7565Minimal.ICON_PAGE, ramColumn(), line, 0, width)
    }

    /**
     * Set the electronic volume (fine contrast), 0..63. Note that the OLED drivers use 0..255.
     *
     * @throws IOException if a transfer fails
     */
    fun setContrast(value: Int) {
        ST7565Minimal.checkContrast(value)
        volume = value
        command(ST7565Minimal.CMD_VOLUME, value)
    }

    /**
     * Set the regulator resistor ratio (coarse contrast), 3.0..6.5 in steps of 0.5.
     *
     * @throws IOException if a transfer fails
     */
    fun setRegulationRatio(ratio: Double) {
        rr = ST7565Minimal.ratioCode(ratio)
        command(ST7565Minimal.CMD_RATIO or rr)
    }

    /**
     * Set the LCD bias, 7 (1/7) or 9 (1/9).
     *
     * @throws IOException if a transfer fails
     */
    fun setBias(bias: Int) {
        ST7565Minimal.checkBias(bias)
        biasValue = bias
        command(ST7565Minimal.CMD_BIAS or (if (bias == 7) 1 else 0))
    }

    /**
     * Set the booster level: ST7565 4, 5 or 6 (must match the capacitor wiring), ST7567 4 or 5.
     *
     * @throws IOException if a transfer fails
     */
    fun setBooster(level: Int) {
        boosterBits = ST7565Minimal.boosterCode(level, st7567)
        command(ST7565Minimal.CMD_BOOSTER, boosterBits)
    }

    /**
     * Switch the internal booster, regulator and follower, for external LCD supplies.
     *
     * @throws IOException if a transfer fails
     */
    fun setPower(boosterOn: Boolean, regulator: Boolean, follower: Boolean) {
        power = (if (boosterOn) 4 else 0) or (if (regulator) 2 else 0) or (if (follower) 1 else 0)
        command(ST7565Minimal.CMD_POWER or power)
    }

    /**
     * Switch the display on or off (RAM and settings are kept).
     *
     * @throws IOException if a transfer fails
     */
    fun setDisplay(on: Boolean) {
        displayOn = on
        command(ST7565Minimal.CMD_DISPLAY or (if (on) 1 else 0))
    }

    /**
     * Enter power save (display off, then all pixels on). Allow 250 ms before removing power.
     *
     * @throws IOException if a transfer fails
     */
    fun sleep() {
        displayOn = false
        sleeping = true
        command(ST7565Minimal.CMD_DISPLAY, ST7565Minimal.CMD_ALL_ON or 1)
    }

    /**
     * Leave power save, switch the display on and wait 100 ms for the LCD voltage.
     *
     * @throws IOException if a transfer fails
     */
    fun wake() {
        displayOn = true
        sleeping = false
        command(ST7565Minimal.CMD_ALL_ON or (if (allPixelsOn) 1 else 0), ST7565Minimal.CMD_DISPLAY or 1)
        ST7565Minimal.sleepMs(100)
    }

    /**
     * Invert the displayed image without changing RAM.
     *
     * @throws IOException if a transfer fails
     */
    fun setInvert(on: Boolean) {
        inverted = on
        command(ST7565Minimal.CMD_INVERT or (if (on) 1 else 0))
    }

    /**
     * Force all pixels on (RAM unchanged).
     *
     * @throws IOException if a transfer fails
     */
    fun setAllOn(on: Boolean) {
        allPixelsOn = on
        command(ST7565Minimal.CMD_ALL_ON or (if (on) 1 else 0))
    }

    /**
     * Mirror columns and/or rows relative to the constructor orientation, then rewrite the picture (changing the SEG
     * direction only affects data written afterwards). The icon line is not rewritten.
     *
     * @throws IOException if a transfer fails
     */
    fun setFlip(horizontal: Boolean, vertical: Boolean) {
        mx = segReverse != horizontal
        my = comReverse != vertical
        command(ST7565Minimal.CMD_SEG or (if (mx) 1 else 0), ST7565Minimal.CMD_COM or (if (my) 8 else 0))
        show()
    }

    /**
     * Set the RAM line shown at COM0 (hardware vertical scroll), 0..63.
     *
     * @throws IOException if a transfer fails
     */
    fun setStartLine(line: Int) {
        scrollLine = line and 0x3F
        command(ST7565Minimal.CMD_START_LINE or scrollLine)
    }

    /**
     * Datasheet-recommended periodic refresh: software reset, every cached setting and power control, the picture.
     *
     * @throws IOException if a transfer fails
     */
    fun refresh() {
        command(ST7565Minimal.CMD_RESET)
        command(*settings())
        if (nLineCount != 0) command(0x85, nLineCount - 1)
        if (highPowerMode) command(0xFF, 0x6B, 0xFE)
        command(ST7565Minimal.CMD_POWER or power)
        show()
        command(ST7565Minimal.CMD_DISPLAY or (if (displayOn) 1 else 0))
    }

    /**
     * Send raw bytes as one command stream.
     *
     * @throws IOException if a transfer fails
     */
    fun sendCommand(vararg bytes: Int) {
        command(*bytes)
    }
}
