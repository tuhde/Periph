package it.uhde.periph.chips.display;

import java.io.IOException;

/**
 * The Full methods shared by the ST7565 command set family: drawing primitives, the icon line, contrast and bias,
 * power control, sleep, invert, all-on test, flip, hardware scroll, periodic refresh and raw commands. Every setting
 * sent is cached, because nothing can be read back.
 */
public interface ST756xFullOps {

    /** @return the driver state these methods work on (the driver itself) */
    ST756xCore core();

    /**
     * Return a framebuffer pixel; out-of-range coordinates read as false.
     *
     * @param x column
     * @param y row
     * @return true if the pixel is set
     */
    default boolean getPixel(int x, int y) {
        ST756xCore c = core();
        return c.canvas.getPixel(x, y);
    }

    /**
     * Set (or clear) the whole framebuffer.
     *
     * @param on true to set every pixel
     */
    default void fill(boolean on) {
        ST756xCore c = core();
        c.canvas.fill(on);
    }

    /**
     * Draw a Bresenham line into the framebuffer.
     *
     * @param x0 start column
     * @param y0 start row
     * @param x1 end column
     * @param y1 end row
     * @param on true to set pixels, false to clear them
     */
    default void drawLine(int x0, int y0, int x1, int y1, boolean on) {
        ST756xCore c = core();
        c.canvas.drawLine(x0, y0, x1, y1, on);
    }

    /**
     * Draw a rectangle outline or a filled rectangle into the framebuffer.
     *
     * @param x    left column
     * @param y    top row
     * @param w    width
     * @param h    height
     * @param on   true to set pixels, false to clear them
     * @param fill true for a filled rectangle
     */
    default void drawRect(int x, int y, int w, int h, boolean on, boolean fill) {
        ST756xCore c = core();
        c.canvas.drawRect(x, y, w, h, on, fill);
    }

    /**
     * Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer, page row by page row.
     *
     * @param x           left column
     * @param y           top row, a multiple of 8
     * @param columns     heightPages groups of columns
     * @param heightPages number of page rows
     * @throws IllegalArgumentException if y is not a multiple of 8 or heightPages is 0
     */
    default void blit(int x, int y, byte[] columns, int heightPages) {
        ST756xCore c = core();
        c.canvas.blit(x, y, columns, heightPages);
    }

    /**
     * Write one framebuffer page to the display RAM (cheaper partial update); out-of-range pages are ignored.
     *
     * @param page page, 0 .. pages - 1
     * @throws IOException if a transfer fails
     */
    default void showPage(int page) throws IOException {
        ST756xCore c = core();
        if (page >= 0 && page < c.pages) c.showPage0(page);
    }

    /**
     * Write the icon line (RAM page 8) at the same column mapping as {@code show()}; bit 0 of each byte is used.
     *
     * @param columns {@code width} bytes
     * @throws IllegalArgumentException if columns does not hold width bytes
     * @throws IOException if a transfer fails
     */
    default void writeIcons(byte[] columns) throws IOException {
        ST756xCore c = core();
        if (columns.length != c.width) throw new IllegalArgumentException("writeIcons expects width bytes");
        byte[] line = new byte[c.width];
        for (int i = 0; i < c.width; i++) line[i] = (byte) (columns[i] & 0x01);
        c.writePage(ST756xCore.ICON_PAGE, c.ramColumn(), line, 0, c.width);
    }

    /**
     * Set the electronic volume (fine contrast). Note that the OLED drivers use 0..255.
     *
     * @param value 0..63
     * @throws IOException if a transfer fails
     */
    default void setContrast(int value) throws IOException {
        ST756xCore c = core();
        ST756xCore.checkContrast(value);
        if (!c.driveOk(c.rr, value)) throw new IllegalArgumentException("contrast exceeds the VLCD limit of this resistor ratio");
        c.contrast = value;
        c.command(ST756xCore.CMD_VOLUME, value);
    }

    /**
     * Set the LCD bias.
     *
     * @param bias 7 (1/7) or 9 (1/9)
     * @throws IOException if a transfer fails
     */
    default void setBias(int bias) throws IOException {
        ST756xCore c = core();
        ST756xCore.checkBias(bias);
        c.bias = bias;
        c.command(ST756xCore.CMD_BIAS | (c.bias == 7 ? 1 : 0));
    }

    /**
     * Switch the internal booster, regulator and follower, for external LCD supplies.
     *
     * @param boosterOn true for the internal booster
     * @param regulator true for the voltage regulator
     * @param follower  true for the voltage follower
     * @throws IOException if a transfer fails
     */
    default void setPower(boolean boosterOn, boolean regulator, boolean follower) throws IOException {
        ST756xCore c = core();
        c.power = (boosterOn ? 4 : 0) | (regulator ? 2 : 0) | (follower ? 1 : 0);
        c.command(ST756xCore.CMD_POWER | c.power);
    }

    /**
     * Switch the display on or off (RAM and settings are kept).
     *
     * @param on true for on
     * @throws IOException if a transfer fails
     */
    default void setDisplay(boolean on) throws IOException {
        ST756xCore c = core();
        c.displayOn = on;
        c.command(ST756xCore.CMD_DISPLAY | (on ? 1 : 0));
    }

    /**
     * Enter power save (display off, then all pixels on). Allow 250 ms before removing power.
     *
     * @throws IOException if a transfer fails
     */
    default void sleep() throws IOException {
        ST756xCore c = core();
        c.displayOn = false;
        c.sleeping = true;
        c.command(ST756xCore.CMD_DISPLAY, ST756xCore.CMD_ALL_ON | 1);
    }

    /**
     * Leave power save, switch the display on and wait 100 ms for the LCD voltage.
     *
     * @throws IOException if a transfer fails
     */
    default void wake() throws IOException {
        ST756xCore c = core();
        c.displayOn = true;
        c.sleeping = false;
        c.command(ST756xCore.CMD_ALL_ON | (c.allOn ? 1 : 0), ST756xCore.CMD_DISPLAY | 1);
        ST756xCore.sleepMs(100);
    }

    /**
     * Invert the displayed image without changing RAM.
     *
     * @param on true to invert
     * @throws IOException if a transfer fails
     */
    default void setInvert(boolean on) throws IOException {
        ST756xCore c = core();
        c.invert = on;
        c.command(ST756xCore.CMD_INVERT | (on ? 1 : 0));
    }

    /**
     * Force all pixels on (RAM unchanged).
     *
     * @param on true for all pixels on
     * @throws IOException if a transfer fails
     */
    default void setAllOn(boolean on) throws IOException {
        ST756xCore c = core();
        c.allOn = on;
        c.command(ST756xCore.CMD_ALL_ON | (on ? 1 : 0));
    }

    /**
     * Mirror columns and/or rows relative to the constructor orientation, then rewrite the picture (changing the SEG
     * direction only affects data written afterwards). The icon line is not rewritten.
     *
     * @param horizontal mirror columns
     * @param vertical   mirror rows
     * @throws IOException if a transfer fails
     */
    default void setFlip(boolean horizontal, boolean vertical) throws IOException {
        ST756xCore c = core();
        c.mx = c.segReverse != horizontal;
        c.my = c.comReverse != vertical;
        c.command(ST756xCore.CMD_SEG | (c.mx ? 1 : 0), ST756xCore.CMD_COM | (c.my ? 8 : 0));
        c.show();
    }

    /**
     * Set the RAM line shown at COM0 (hardware vertical scroll).
     *
     * @param line 0..63
     * @throws IOException if a transfer fails
     */
    default void setStartLine(int line) throws IOException {
        ST756xCore c = core();
        c.startLine = line & 0x3F;
        c.command(ST756xCore.CMD_START_LINE | c.startLine);
    }

    /**
     * Datasheet-recommended periodic refresh: software reset, every cached setting and power control, the picture.
     *
     * @throws IOException if a transfer fails
     */
    default void refresh() throws IOException {
        ST756xCore c = core();
        c.command(ST756xCore.CMD_RESET);
        if (c.variant == ST756xVariant.UC1701 || c.variant == ST756xVariant.NT7534) ST756xCore.sleepMs(10);
        c.command(c.settings());
        if (c.nLine != 0) c.command(0x85, c.nLine - 1);
        if (c.highPower) c.command(0xFF, 0x6B, 0xFE);
        c.command(ST756xCore.CMD_POWER | c.power);
        c.show();
        c.command(ST756xCore.CMD_DISPLAY | (c.displayOn ? 1 : 0));
    }

    /**
     * Send raw bytes as one command stream.
     *
     * @param bytes command bytes
     * @throws IOException if a transfer fails
     */
    default void sendCommand(int... bytes) throws IOException {
        ST756xCore c = core();
        c.command(bytes);
    }
}
