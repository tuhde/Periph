package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.DisplayConn

/**
 * PCD8544 LCD controller-driver — full driver (4-wire SPI).
 *
 * <p>Extends {@link PCD8544Minimal} with drawing primitives, contrast and drive settings, display modes, power-down,
 * refresh and raw commands. Every setting sent is cached, because nothing can be read back.
 */
@CompileStatic
class PCD8544Full extends PCD8544Minimal {

    /**
     * Construct the driver and initialise the panel; arguments as for {@link PCD8544Minimal}.
     *
     * @param connection      display connection (CS, D/C, RES)
     * @param contrast        LCD voltage VOP, 0..90
     * @param bias            bias system BS, 0..7
     * @param tempCoefficient VLCD temperature coefficient, 0..3
     */
    PCD8544Full(DisplayConn connection, int contrast = 60, int bias = 3, int tempCoefficient = 0) throws IOException {
        super(connection, contrast, bias, tempCoefficient)
    }

    /** @return the framebuffer pixel; out-of-range coordinates read as false */
    boolean getPixel(int x, int y) {
        canvas.getPixel(x, y)
    }

    /** Set (or clear) the whole framebuffer. */
    void fill(boolean on = true) {
        canvas.fill(on)
    }

    /** Draw a Bresenham line into the framebuffer. */
    void drawLine(int x0, int y0, int x1, int y1, boolean on = true) {
        canvas.drawLine(x0, y0, x1, y1, on)
    }

    /** Draw a rectangle outline or a filled rectangle into the framebuffer. */
    void drawRect(int x, int y, int w, int h, boolean on = true, boolean fill = false) {
        canvas.drawRect(x, y, w, h, on, fill)
    }

    /**
     * Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer, bank row by bank row.
     *
     * @throws IllegalArgumentException if y is not a multiple of 8 or heightPages is 0
     */
    void blit(int x, int y, byte[] columns, int heightPages = 1) {
        canvas.blit(x, y, columns, heightPages)
    }

    /** Write one framebuffer bank (0..5) to the display RAM; other values are ignored. */
    void showPage(int page) throws IOException {
        if (page < 0 || page >= PAGES) return
        setAddress(page)
        bus.writeData(canvas.data(), page * WIDTH, WIDTH)
    }

    private void extended(int value) throws IOException {
        command(CMD_EXTENDED, value, CMD_FUNCTION)
    }

    /** Set the LCD voltage VOP, 0..90 (90 gives 8.46 V; 0 switches the generator off). */
    void setContrast(int value) throws IOException {
        vop = check(value, 90, 'contrast')
        extended(CMD_VOP | value)
    }

    /** Set the bias system BS, 0..7, giving 1/(11 - BS) bias. */
    void setBias(int value) throws IOException {
        biasSystem = check(value, 7, 'bias')
        extended(CMD_BIAS | value)
    }

    /** Set the VLCD temperature coefficient, 0..3 (about 1, 9, 17 and 24 mV/K). */
    void setTempCoefficient(int tc) throws IOException {
        tempBits = check(tc, 3, 'tempCoefficient')
        extended(CMD_TEMP | tc)
    }

    /** Blank the display, or restore the normal, inverse or all-on mode (RAM is kept). */
    void setDisplay(boolean on) throws IOException {
        displayEnabled = on
        command(mode())
    }

    /** Invert the image without changing RAM. While off or all-on only the cached state changes. */
    void setInvert(boolean on) throws IOException {
        inverted = on
        if (displayEnabled && !allPixelsOn) command(mode())
    }

    /** Force all segments on (RAM unchanged). While the display is off only the cached state changes. */
    void setAllOn(boolean on) throws IOException {
        allPixelsOn = on
        if (displayEnabled) command(mode())
    }

    /** Blank the display, zero the RAM (the framebuffer is kept) and enter power-down. */
    void sleep() throws IOException {
        command(CMD_BLANK)
        writeBlank()
        command(CMD_POWER_DOWN)
    }

    /** Leave power-down, rewrite the RAM from the framebuffer and restore the display mode. */
    void wake() throws IOException {
        command(CMD_FUNCTION)
        show()
        command(mode())
    }

    /** Hardware reset, every cached setting, the picture and the display mode. */
    void refresh() throws IOException {
        bus.hardwareReset()
        sendSettings()
        show()
        command(mode())
    }

    /** Send raw command bytes. The caller must leave the basic instruction set (H = 0) selected. */
    void sendCommand(int... values) throws IOException {
        command(values)
    }
}
