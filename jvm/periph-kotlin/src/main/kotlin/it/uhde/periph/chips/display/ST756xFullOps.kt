package it.uhde.periph.chips.display

/**
 * The Full methods shared by the ST7565 command set family: drawing primitives, the icon line, contrast and bias,
 * power control, sleep, invert, all-on test, flip, hardware scroll, periodic refresh and raw commands. Every setting
 * sent is cached, because nothing can be read back.
 */
interface ST756xFullOps {

    /** The driver state these methods work on (the driver itself). */
    val core: ST756xCore

    /** Return a framebuffer pixel; out-of-range coordinates read as false. */
    fun getPixel(x: Int, y: Int): Boolean = core.canvas.getPixel(x, y)

    /** Set (or clear) the whole framebuffer. */
    fun fill(on: Boolean) {
        core.canvas.fill(on)
    }

    /** Draw a Bresenham line into the framebuffer. */
    fun drawLine(x0: Int, y0: Int, x1: Int, y1: Int, on: Boolean) {
        core.canvas.drawLine(x0, y0, x1, y1, on)
    }

    /** Draw a rectangle outline or a filled rectangle into the framebuffer. */
    fun drawRect(x: Int, y: Int, w: Int, h: Int, on: Boolean, fill: Boolean) {
        core.canvas.drawRect(x, y, w, h, on, fill)
    }

    /**
     * Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer, page row by page row.
     *
     * @throws IllegalArgumentException if y is not a multiple of 8 or heightPages is 0
     */
    fun blit(x: Int, y: Int, columns: ByteArray, heightPages: Int) {
        core.canvas.blit(x, y, columns, heightPages)
    }

    /**
     * Write one framebuffer page to the display RAM (cheaper partial update); out-of-range pages are ignored.
     *
     * @throws IOException if a transfer fails
     */
    fun showPage(page: Int) {
        if (page in 0 until core.pages) core.showPage0(page)
    }

    /**
     * Write the icon line (RAM page 8) at the same column mapping as [show]; bit 0 of each byte is used.
     *
     * @param columns `width` bytes
     * @throws IllegalArgumentException if columns does not hold width bytes
     * @throws IOException if a transfer fails
     */
    fun writeIcons(columns: ByteArray) {
        require(columns.size == core.columns) { "writeIcons expects width bytes" }
        val line = ByteArray(core.columns) { (columns[it].toInt() and 0x01).toByte() }
        core.writePage(ST756xCore.ICON_PAGE, core.ramColumn(), line, 0, core.columns)
    }

    /**
     * Set the electronic volume (fine contrast), 0..63. Note that the OLED drivers use 0..255.
     *
     * @throws IOException if a transfer fails
     */
    fun setContrast(value: Int) {
        ST756xCore.checkContrast(value)
        core.checkDrive(core.rr, value)
        core.volume = value
        core.command(ST756xCore.CMD_VOLUME, value)
    }

    /**
     * Set the LCD bias, 7 (1/7) or 9 (1/9).
     *
     * @throws IOException if a transfer fails
     */
    fun setBias(bias: Int) {
        ST756xCore.checkBias(bias)
        core.biasValue = bias
        core.command(ST756xCore.CMD_BIAS or (if (bias == 7) 1 else 0))
    }

    /**
     * Switch the internal booster, regulator and follower, for external LCD supplies.
     *
     * @throws IOException if a transfer fails
     */
    fun setPower(boosterOn: Boolean, regulator: Boolean, follower: Boolean) {
        core.power = (if (boosterOn) 4 else 0) or (if (regulator) 2 else 0) or (if (follower) 1 else 0)
        core.command(ST756xCore.CMD_POWER or core.power)
    }

    /**
     * Switch the display on or off (RAM and settings are kept).
     *
     * @throws IOException if a transfer fails
     */
    fun setDisplay(on: Boolean) {
        core.displayOn = on
        core.command(ST756xCore.CMD_DISPLAY or (if (on) 1 else 0))
    }

    /**
     * Enter power save (display off, then all pixels on). Allow 250 ms before removing power.
     *
     * @throws IOException if a transfer fails
     */
    fun sleep() {
        core.displayOn = false
        core.sleeping = true
        core.command(ST756xCore.CMD_DISPLAY, ST756xCore.CMD_ALL_ON or 1)
    }

    /**
     * Leave power save, switch the display on and wait 100 ms for the LCD voltage.
     *
     * @throws IOException if a transfer fails
     */
    fun wake() {
        core.displayOn = true
        core.sleeping = false
        core.command(ST756xCore.CMD_ALL_ON or (if (core.allPixelsOn) 1 else 0), ST756xCore.CMD_DISPLAY or 1)
        ST756xCore.sleepMs(100)
    }

    /**
     * Invert the displayed image without changing RAM.
     *
     * @throws IOException if a transfer fails
     */
    fun setInvert(on: Boolean) {
        core.inverted = on
        core.command(ST756xCore.CMD_INVERT or (if (on) 1 else 0))
    }

    /**
     * Force all pixels on (RAM unchanged).
     *
     * @throws IOException if a transfer fails
     */
    fun setAllOn(on: Boolean) {
        core.allPixelsOn = on
        core.command(ST756xCore.CMD_ALL_ON or (if (on) 1 else 0))
    }

    /**
     * Mirror columns and/or rows relative to the constructor orientation, then rewrite the picture (changing the SEG
     * direction only affects data written afterwards). The icon line is not rewritten.
     *
     * @throws IOException if a transfer fails
     */
    fun setFlip(horizontal: Boolean, vertical: Boolean) {
        core.mx = core.segReverse != horizontal
        core.my = core.comReverse != vertical
        core.command(ST756xCore.CMD_SEG or (if (core.mx) 1 else 0), ST756xCore.CMD_COM or (if (core.my) 8 else 0))
        core.show()
    }

    /**
     * Set the RAM line shown at COM0 (hardware vertical scroll), 0..63.
     *
     * @throws IOException if a transfer fails
     */
    fun setStartLine(line: Int) {
        core.scrollLine = line and 0x3F
        core.command(ST756xCore.CMD_START_LINE or core.scrollLine)
    }

    /**
     * Datasheet-recommended periodic refresh: software reset, every cached setting and power control, the picture.
     *
     * @throws IOException if a transfer fails
     */
    fun refresh() {
        core.command(ST756xCore.CMD_RESET)
        if (core.variant == ST756xVariant.UC1701 || core.variant == ST756xVariant.NT7534) ST756xCore.sleepMs(10)
        core.command(*core.settings())
        if (core.nLineCount != 0) core.command(0x85, core.nLineCount - 1)
        if (core.highPowerMode) core.command(0xFF, 0x6B, 0xFE)
        core.command(ST756xCore.CMD_POWER or core.power)
        core.show()
        core.command(ST756xCore.CMD_DISPLAY or (if (core.displayOn) 1 else 0))
    }

    /**
     * Send raw bytes as one command stream.
     *
     * @throws IOException if a transfer fails
     */
    fun sendCommand(vararg bytes: Int) {
        core.command(*bytes)
    }
}
