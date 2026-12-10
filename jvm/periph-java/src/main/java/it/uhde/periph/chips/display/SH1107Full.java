package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * SH1107 OLED controller-driver — full driver.
 *
 * <p>Extends {@link SH1107Minimal} with drawing primitives, contrast, sleep, invert, all-on test, flip, hardware
 * scroll (display start line), display offset, multiplex ratio, clock / oscillator, pre-charge, VCOM level,
 * DC-DC control, addressing mode, status and RAM reads (I2C only) and raw commands.
 */
public class SH1107Full extends SH1107Minimal {

    /**
     * Construct the driver and run the initialisation sequence (about 150 ms).
     *
     * @param connection   connection at 0x3C or 0x3D
     * @param width        visible columns, 1..128
     * @param height       rows, a multiple of 8, 8..128
     * @param internalDcdc true for the internal charge pump, false for an external VPP
     * @throws IllegalArgumentException if width or height is out of range
     * @throws IOException              if a transfer fails
     */
    public SH1107Full(Connection connection, int width, int height, boolean internalDcdc)
            throws IOException {
        super(connection, width, height, internalDcdc);
    }

    /** Construct with the defaults 128 x 128 and the internal DC-DC. */
    public SH1107Full(Connection connection) throws IOException {
        super(connection);
    }

    /** Construct on an explicit transport (used by {@link SH1107SpiFull}). */
    protected SH1107Full(MonoOledBus bus, int width, int height, boolean internalDcdc)
            throws IOException {
        super(bus, width, height, internalDcdc);
    }

    // ---- framebuffer -----------------------------------------------------------------------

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
     * @param w    width in pixels
     * @param h    height in pixels
     * @param on   true to set pixels, false to clear them
     * @param fill true for a filled rectangle
     */
    public void drawRect(int x, int y, int w, int h, boolean on, boolean fill) {
        canvas.drawRect(x, y, w, h, on, fill);
    }

    /**
     * Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer. {@code columns} holds
     * {@code heightPages} groups of columns, page by page: byte {@code p * n + c} is column {@code c} of page row
     * {@code p} (n = length / heightPages). The bitmap is clipped to the framebuffer.
     *
     * @param x           left column of the bitmap
     * @param y           top row, a multiple of 8
     * @param columns     bitmap bytes
     * @param heightPages number of 8-pixel-high rows of the bitmap
     * @throws IllegalArgumentException if y is not a multiple of 8
     */
    public void blit(int x, int y, byte[] columns, int heightPages) {
        canvas.blit(x, y, columns, heightPages);
    }

    /**
     * Write one framebuffer page to the display RAM (cheaper partial update); out-of-range pages are ignored.
     *
     * @param page page 0 .. height / 8 - 1
     * @throws IOException if a transfer fails
     */
    public void showPage(int page) throws IOException {
        if (page >= 0 && page < pages) showPage0(page);
    }

    // ---- display control -------------------------------------------------------------------

    /**
     * Set the segment output current (contrast).
     *
     * @param value 0..255 (reset 0x80)
     * @throws IOException if a transfer fails
     */
    public void setContrast(int value) throws IOException {
        command(CMD_CONTRAST, value & 0xFF);
    }

    /**
     * Switch the display on or off (RAM and settings are kept).
     *
     * @param on true for display on
     * @throws IOException if a transfer fails
     */
    public void setDisplay(boolean on) throws IOException {
        command(CMD_DISPLAY | (on ? 1 : 0));
    }

    /**
     * Display off; the DC-DC stops, RAM and settings are kept and stay writable.
     *
     * @throws IOException if a transfer fails
     */
    public void sleep() throws IOException {
        setDisplay(false);
    }

    /**
     * Display on, then wait 100 ms for VPP when the internal DC-DC is used.
     *
     * @throws IOException if a transfer fails
     */
    public void wake() throws IOException {
        setDisplay(true);
        sleepMs(dcdc ? 100 : 50);
    }

    /**
     * Invert the displayed image without changing RAM.
     *
     * @param on true to invert
     * @throws IOException if a transfer fails
     */
    public void setInvert(boolean on) throws IOException {
        command(CMD_INVERT | (on ? 1 : 0));
    }

    /**
     * Force all pixels on (test mode, RAM unchanged).
     *
     * @param on true to light every pixel
     * @throws IOException if a transfer fails
     */
    public void setAllOn(boolean on) throws IOException {
        command(CMD_ALL_ON | (on ? 1 : 0));
    }

    /**
     * Mirror columns (segment re-map) and/or rows (COM scan direction); the framebuffer is unchanged.
     *
     * @param horizontal true to reverse the segment mapping (ADC = 1)
     * @param vertical   true to reverse the COM scan direction (0xC8)
     * @throws IOException if a transfer fails
     */
    public void setFlip(boolean horizontal, boolean vertical) throws IOException {
        adc = horizontal ? 1 : 0;
        scan = vertical ? 1 : 0;
        command(CMD_SEG_REMAP | adc, CMD_SCAN | (scan << 3));
    }

    /**
     * Set the RAM line shown at COM0 (hardware vertical scroll).
     *
     * @param line 0..127
     * @throws IOException if a transfer fails
     */
    public void setStartLine(int line) throws IOException {
        command(CMD_START_LINE, line & 0x7F);
    }

    /**
     * Shift the COM mapping.
     *
     * @param offset 0..127
     * @throws IOException if a transfer fails
     */
    public void setDisplayOffset(int offset) throws IOException {
        command(CMD_OFFSET, offset & 0x7F);
    }

    /**
     * Set the multiplex ratio.
     *
     * @param ratio 1..128
     * @throws IOException if a transfer fails
     */
    public void setMultiplex(int ratio) throws IOException {
        command(CMD_MULTIPLEX, (ratio - 1) & 0x7F);
    }

    /**
     * Set the clock divide ratio and oscillator frequency.
     *
     * @param divide divide ratio, 1..16
     * @param osc    oscillator setting, 0..15 (5 = nominal)
     * @throws IOException if a transfer fails
     */
    public void setClock(int divide, int osc) throws IOException {
        command(CMD_CLOCK, ((osc & 0x0F) << 4) | ((divide - 1) & 0x0F));
    }

    /**
     * Set the pre-charge and discharge periods in display clocks.
     *
     * @param precharge 0..15 (0 = none)
     * @param discharge 1..15
     * @throws IOException if a transfer fails
     */
    public void setPrecharge(int precharge, int discharge) throws IOException {
        command(CMD_PRECHARGE, ((discharge & 0x0F) << 4) | (precharge & 0x0F));
    }

    /**
     * Set the VCOM deselect level.
     *
     * @param value 0..255 (reset 0x35; beta = 0.430 + 0.006415 x value up to 0x3F)
     * @throws IOException if a transfer fails
     */
    public void setVcomDeselect(int value) throws IOException {
        command(CMD_VCOM, value & 0xFF);
    }

    /**
     * Switch the internal DC-DC on or off and set its switching frequency (call with the display off).
     *
     * @param on   true for the internal DC-DC, false for an external VPP
     * @param freq switching frequency 0..7 (0.6 .. 1.3 x SF)
     * @throws IllegalArgumentException if freq is out of range
     * @throws IOException              if a transfer fails
     */
    public void setDcdc(boolean on, int freq) throws IOException {
        if (freq < 0 || freq > 7) throw new IllegalArgumentException("freq must be 0..7");
        dcdc = on;
        command(CMD_DCDC, 0x80 | (freq << 1) | (on ? 1 : 0));
    }

    /** Switch the internal DC-DC on or off at the lowest switching frequency (see the two-argument overload). */
    public void setDcdc(boolean on) throws IOException {
        setDcdc(on, 0);
    }

    /**
     * Select page or vertical addressing; {@link #show()} then uses the matching write procedure.
     *
     * @param vertical false for page addressing (reset), true for vertical addressing
     * @throws IOException if a transfer fails
     */
    public void setAddressingMode(boolean vertical) throws IOException {
        this.vertical = vertical;
        command(CMD_ADDRESSING | (vertical ? 1 : 0));
    }

    // ---- reads and raw access --------------------------------------------------------------

    /**
     * Read the status byte (I2C only).
     *
     * @return bit 7 BUSY, bit 6 = 1 when the display is off, bits 5..0 the chip ID 0x07
     * @throws IOException                   if the read fails
     * @throws UnsupportedOperationException on SPI (write-only)
     */
    public int readStatus() throws IOException {
        if (!bus.canRead()) throw new UnsupportedOperationException("the SPI interface is write-only");
        return bus.readStatus();
    }

    /**
     * Read {@code n} bytes (at most 30) of display RAM (I2C only); the dummy byte after an address change is discarded.
     *
     * @param page   RAM page 0..15
     * @param column start RAM column
     * @param n      number of bytes
     * @return the RAM bytes
     * @throws IOException                   if address or read fail
     * @throws UnsupportedOperationException on SPI (write-only)
     */
    public byte[] readPage(int page, int column, int n) throws IOException {
        if (!bus.canRead()) throw new UnsupportedOperationException("the SPI interface is write-only");
        bus.writeCommands(addressBytes(page, column));
        return bus.readRam(n);
    }

    /**
     * Send raw bytes as one command stream.
     *
     * @param bytes command and argument bytes
     * @throws IOException if a transfer fails
     */
    public void sendCommand(int... bytes) throws IOException {
        command(bytes);
    }
}
