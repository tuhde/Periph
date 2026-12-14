package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;

import java.io.IOException;

/**
 * ST7565 LCD controller-driver — full driver (4-wire SPI).
 *
 * <p>Extends {@link ST7565Minimal} with drawing primitives, the icon line, contrast and drive settings, power
 * control, sleep, invert, all-on test, flip, hardware scroll, periodic refresh and raw commands. Every setting sent
 * is cached, because nothing can be read back.
 */
public class ST7565Full extends ST7565Minimal {

    /**
     * Construct the driver and initialise the panel (about 100 ms).
     *
     * @param connection      display connection (CS, D/C = A0, RES = RSTB)
     * @param width           visible columns, 1..132
     * @param height          rows, a multiple of 8, 8..64
     * @param columnOffset    first SEG output wired to the panel; columnOffset + width at most 132
     * @param bias            LCD bias, 7 (1/7) or 9 (1/9)
     * @param regulationRatio voltage regulator resistor ratio, 3.0..6.5 in steps of 0.5
     * @param contrast        electronic volume, 0..63
     * @param booster         booster level, 4, 5 or 6
     * @param segReverse      reverse the SEG direction
     * @param comReverse      reverse the COM direction
     * @throws IllegalArgumentException if a setting is out of range
     * @throws IOException              if a transfer fails
     */
    public ST7565Full(DisplayConn connection, int width, int height, int columnOffset, int bias, double regulationRatio,
                         int contrast, int booster, boolean segReverse, boolean comReverse)
            throws IOException {
        super(connection, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse);
    }

    /** Construct with the defaults 128 x 64, column offset 4, bias 9, ratio 6.5, contrast 22, booster 4, SEG normal, COM reversed. */
    public ST7565Full(DisplayConn connection) throws IOException {
        super(connection);
    }

    /** Construct on an explicit transport (used by the ST7567 classes). */
    protected ST7565Full(MonoOledBus bus, boolean st7567, int width, int height, int columnOffset, int bias, double regulationRatio,
                         int contrast, int booster, boolean segReverse, boolean comReverse) throws IOException {
        super(bus, st7567, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse);
    }

    /**
     * Return a framebuffer pixel; out-of-range coordinates read as false.
     *
     * @param x column
     * @param y row
     * @return true if the pixel is set
     */
    public boolean getPixel(int x, int y) {
        return canvas.getPixel(x, y);
    }

    /**
     * Set (or clear) the whole framebuffer.
     *
     * @param on true to set every pixel
     */
    public void fill(boolean on) {
        canvas.fill(on);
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
    public void drawLine(int x0, int y0, int x1, int y1, boolean on) {
        canvas.drawLine(x0, y0, x1, y1, on);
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
    public void drawRect(int x, int y, int w, int h, boolean on, boolean fill) {
        canvas.drawRect(x, y, w, h, on, fill);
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
    public void blit(int x, int y, byte[] columns, int heightPages) {
        canvas.blit(x, y, columns, heightPages);
    }

    /**
     * Write one framebuffer page to the display RAM (cheaper partial update); out-of-range pages are ignored.
     *
     * @param page page, 0 .. pages - 1
     * @throws IOException if a transfer fails
     */
    public void showPage(int page) throws IOException {
        if (page >= 0 && page < pages) showPage0(page);
    }

    /**
     * Write the icon line (RAM page 8) at the same column mapping as {@code show()}; bit 0 of each byte is used.
     *
     * @param columns {@code width} bytes
     * @throws IllegalArgumentException if columns does not hold width bytes
     * @throws IOException if a transfer fails
     */
    public void writeIcons(byte[] columns) throws IOException {
        if (columns.length != width) throw new IllegalArgumentException("writeIcons expects width bytes");
        byte[] line = new byte[width];
        for (int i = 0; i < width; i++) line[i] = (byte) (columns[i] & 0x01);
        writePage(ICON_PAGE, ramColumn(), line, 0, width);
    }

    /**
     * Set the electronic volume (fine contrast). Note that the OLED drivers use 0..255.
     *
     * @param value 0..63
     * @throws IOException if a transfer fails
     */
    public void setContrast(int value) throws IOException {
        checkContrast(value);
        contrast = value;
        command(CMD_VOLUME, value);
    }

    /**
     * Set the regulator resistor ratio (coarse contrast).
     *
     * @param ratio 3.0..6.5 in steps of 0.5
     * @throws IOException if a transfer fails
     */
    public void setRegulationRatio(double ratio) throws IOException {
        rr = ratioCode(ratio);
        command(CMD_RATIO | rr);
    }

    /**
     * Set the LCD bias.
     *
     * @param bias 7 (1/7) or 9 (1/9)
     * @throws IOException if a transfer fails
     */
    public void setBias(int bias) throws IOException {
        checkBias(bias);
        this.bias = bias;
        command(CMD_BIAS | (bias == 7 ? 1 : 0));
    }

    /**
     * Set the booster level.
     *
     * @param level ST7565 4, 5 or 6 (must match the capacitor wiring), ST7567 4 or 5
     * @throws IOException if a transfer fails
     */
    public void setBooster(int level) throws IOException {
        booster = boosterCode(level, st7567);
        command(CMD_BOOSTER, booster);
    }

    /**
     * Switch the internal booster, regulator and follower, for external LCD supplies.
     *
     * @param boosterOn true for the internal booster
     * @param regulator true for the voltage regulator
     * @param follower  true for the voltage follower
     * @throws IOException if a transfer fails
     */
    public void setPower(boolean boosterOn, boolean regulator, boolean follower) throws IOException {
        power = (boosterOn ? 4 : 0) | (regulator ? 2 : 0) | (follower ? 1 : 0);
        command(CMD_POWER | power);
    }

    /**
     * Switch the display on or off (RAM and settings are kept).
     *
     * @param on true for on
     * @throws IOException if a transfer fails
     */
    public void setDisplay(boolean on) throws IOException {
        displayOn = on;
        command(CMD_DISPLAY | (on ? 1 : 0));
    }

    /**
     * Enter power save (display off, then all pixels on). Allow 250 ms before removing power.
     *
     * @throws IOException if a transfer fails
     */
    public void sleep() throws IOException {
        displayOn = false;
        sleeping = true;
        command(CMD_DISPLAY, CMD_ALL_ON | 1);
    }

    /**
     * Leave power save, switch the display on and wait 100 ms for the LCD voltage.
     *
     * @throws IOException if a transfer fails
     */
    public void wake() throws IOException {
        displayOn = true;
        sleeping = false;
        command(CMD_ALL_ON | (allOn ? 1 : 0), CMD_DISPLAY | 1);
        sleepMs(100);
    }

    /**
     * Invert the displayed image without changing RAM.
     *
     * @param on true to invert
     * @throws IOException if a transfer fails
     */
    public void setInvert(boolean on) throws IOException {
        invert = on;
        command(CMD_INVERT | (on ? 1 : 0));
    }

    /**
     * Force all pixels on (RAM unchanged).
     *
     * @param on true for all pixels on
     * @throws IOException if a transfer fails
     */
    public void setAllOn(boolean on) throws IOException {
        allOn = on;
        command(CMD_ALL_ON | (on ? 1 : 0));
    }

    /**
     * Mirror columns and/or rows relative to the constructor orientation, then rewrite the picture (changing the SEG
     * direction only affects data written afterwards). The icon line is not rewritten.
     *
     * @param horizontal mirror columns
     * @param vertical   mirror rows
     * @throws IOException if a transfer fails
     */
    public void setFlip(boolean horizontal, boolean vertical) throws IOException {
        mx = segReverse != horizontal;
        my = comReverse != vertical;
        command(CMD_SEG | (mx ? 1 : 0), CMD_COM | (my ? 8 : 0));
        show();
    }

    /**
     * Set the RAM line shown at COM0 (hardware vertical scroll).
     *
     * @param line 0..63
     * @throws IOException if a transfer fails
     */
    public void setStartLine(int line) throws IOException {
        startLine = line & 0x3F;
        command(CMD_START_LINE | startLine);
    }

    /**
     * Datasheet-recommended periodic refresh: software reset, every cached setting and power control, the picture.
     *
     * @throws IOException if a transfer fails
     */
    public void refresh() throws IOException {
        command(CMD_RESET);
        command(settings());
        if (nLine != 0) command(0x85, nLine - 1);
        if (highPower) command(0xFF, 0x6B, 0xFE);
        command(CMD_POWER | power);
        show();
        command(CMD_DISPLAY | (displayOn ? 1 : 0));
    }

    /**
     * Send raw bytes as one command stream.
     *
     * @param bytes command bytes
     * @throws IOException if a transfer fails
     */
    public void sendCommand(int... bytes) throws IOException {
        command(bytes);
    }
}
