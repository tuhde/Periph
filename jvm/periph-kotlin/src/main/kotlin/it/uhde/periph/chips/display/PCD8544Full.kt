package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * PCD8544 LCD controller-driver — full driver (4-wire SPI).
 *
 * Extends [PCD8544Minimal] with drawing primitives, contrast and drive settings, display modes, power-down, refresh
 * and raw commands. Every setting sent is cached, because nothing can be read back. Constructor arguments are those
 * of [PCD8544Minimal].
 */
open class PCD8544Full(connection: DisplayConn, contrast: Int = 60, bias: Int = 3, tempCoefficient: Int = 0) :
    PCD8544Minimal(connection, contrast, bias, tempCoefficient) {

    /** @return the framebuffer pixel; out-of-range coordinates read as false */
    fun getPixel(x: Int, y: Int): Boolean = canvas.getPixel(x, y)

    /** Set (or clear) the whole framebuffer. */
    @JvmOverloads
    fun fill(on: Boolean = true) = canvas.fill(on)

    /** Draw a Bresenham line into the framebuffer. */
    @JvmOverloads
    fun drawLine(x0: Int, y0: Int, x1: Int, y1: Int, on: Boolean = true) = canvas.drawLine(x0, y0, x1, y1, on)

    /** Draw a rectangle outline or a filled rectangle into the framebuffer. */
    @JvmOverloads
    fun drawRect(x: Int, y: Int, w: Int, h: Int, on: Boolean = true, fill: Boolean = false) =
        canvas.drawRect(x, y, w, h, on, fill)

    /**
     * Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer, bank row by bank row.
     *
     * @throws IllegalArgumentException if y is not a multiple of 8 or heightPages is 0
     */
    @JvmOverloads
    fun blit(x: Int, y: Int, columns: ByteArray, heightPages: Int = 1) = canvas.blit(x, y, columns, heightPages)

    /** Write one framebuffer bank (0..5) to the display RAM; other values are ignored. */
    fun showPage(page: Int) {
        if (page !in 0 until PAGES) return
        setAddress(page)
        bus.writeData(canvas.data, page * WIDTH, WIDTH)
    }

    private fun extended(value: Int) = command(CMD_EXTENDED, value, CMD_FUNCTION)

    /** Set the LCD voltage VOP, 0..90 (90 gives 8.46 V; 0 switches the generator off). */
    fun setContrast(value: Int) {
        vop = check(value, 90, "contrast")
        extended(CMD_VOP or value)
    }

    /** Set the bias system BS, 0..7, giving 1/(11 - BS) bias. */
    fun setBias(value: Int) {
        biasSystem = check(value, 7, "bias")
        extended(CMD_BIAS or value)
    }

    /** Set the VLCD temperature coefficient, 0..3 (about 1, 9, 17 and 24 mV/K). */
    fun setTempCoefficient(tc: Int) {
        tempBits = check(tc, 3, "tempCoefficient")
        extended(CMD_TEMP or tc)
    }

    /** Blank the display, or restore the normal, inverse or all-on mode (RAM is kept). */
    fun setDisplay(on: Boolean) {
        displayEnabled = on
        command(mode())
    }

    /** Invert the image without changing RAM. While off or all-on only the cached state changes. */
    fun setInvert(on: Boolean) {
        inverted = on
        if (displayEnabled && !allPixelsOn) command(mode())
    }

    /** Force all segments on (RAM unchanged). While the display is off only the cached state changes. */
    fun setAllOn(on: Boolean) {
        allPixelsOn = on
        if (displayEnabled) command(mode())
    }

    /** Blank the display, zero the RAM (the framebuffer is kept) and enter power-down. */
    fun sleep() {
        command(CMD_BLANK)
        writeBlank()
        command(CMD_POWER_DOWN)
    }

    /** Leave power-down, rewrite the RAM from the framebuffer and restore the display mode. */
    fun wake() {
        command(CMD_FUNCTION)
        show()
        command(mode())
    }

    /** Hardware reset, every cached setting, the picture and the display mode. */
    fun refresh() {
        bus.hardwareReset()
        sendSettings()
        show()
        command(mode())
    }

    /** Send raw command bytes. The caller must leave the basic instruction set (H = 0) selected. */
    fun sendCommand(vararg values: Int) = command(*values)
}
