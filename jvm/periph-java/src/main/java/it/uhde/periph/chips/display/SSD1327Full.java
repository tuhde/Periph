package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * SSD1327 OLED controller-driver — full driver.
 *
 * <p>Extends {@link SSD1327Minimal} with drawing primitives, bitmaps, partial updates, contrast, sleep, invert /
 * all-on tests, flip and remap, start line, offset, multiplex ratio, clock, phase length, second pre-charge,
 * pre-charge voltage, VCOMH, gray table, VDD regulator, external VSL, GPIO, command lock, hardware horizontal
 * scroll and raw commands.
 */
public class SSD1327Full extends SSD1327Minimal {

    /**
     * Construct the driver and run the initialisation sequence (about 500 ms).
     *
     * @param connection connection at 0x3C or 0x3D
     * @param width      visible columns, even, 2..128
     * @param height     rows, 16..128
     * @param remap      value for the {@code 0xA0} re-map command
     * @throws IllegalArgumentException if width or height is out of range
     * @throws IOException              if a transfer fails
     */
    public SSD1327Full(Connection connection, int width, int height, int remap) throws IOException {
        super(connection, width, height, remap);
    }

    /** Construct with the defaults 128 x 128 and the reset-value remap. */
    public SSD1327Full(Connection connection) throws IOException {
        super(connection);
    }

    /** Construct on an explicit transport (used by {@link SSD1327SpiFull}). */
    protected SSD1327Full(MonoOledBus bus, int width, int height, int remap) throws IOException {
        super(bus, width, height, remap);
    }

    // ---- framebuffer -----------------------------------------------------------------------

    /**
     * Return a framebuffer pixel; out-of-range coordinates read as 0.
     *
     * @param x column
     * @param y row
     * @return gray level 0..15
     */
    public int getPixel(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) return 0;
        return (fb[y * rowBytes + (x >> 1)] >> (4 * (x & 1))) & 0x0F;
    }

    /**
     * Set the whole framebuffer to a gray level.
     *
     * @param gray gray level 0..15
     */
    public void fill(int gray) {
        clear(gray);
    }

    /** Set the whole framebuffer to gray level 15. */
    public void fill() {
        clear(GRAY_MAX);
    }

    /**
     * Draw a Bresenham line into the framebuffer.
     *
     * @param x0   start column
     * @param y0   start row
     * @param x1   end column
     * @param y1   end row
     * @param gray gray level 0..15
     */
    public void drawLine(int x0, int y0, int x1, int y1, int gray) {
        int dx = Math.abs(x1 - x0);
        int dy = -Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx + dy;
        while (true) {
            setPixel(x0, y0, gray);
            if (x0 == x1 && y0 == y1) break;
            int e2 = 2 * err;
            if (e2 >= dy) {
                err += dy;
                x0 += sx;
            }
            if (e2 <= dx) {
                err += dx;
                y0 += sy;
            }
        }
    }

    /** Draw a line at gray level 15. */
    public void drawLine(int x0, int y0, int x1, int y1) {
        drawLine(x0, y0, x1, y1, GRAY_MAX);
    }

    /**
     * Draw a rectangle outline or a filled rectangle into the framebuffer.
     *
     * @param x    left column
     * @param y    top row
     * @param w    width in pixels
     * @param h    height in pixels
     * @param gray gray level 0..15
     * @param fill true for a filled rectangle
     */
    public void drawRect(int x, int y, int w, int h, int gray, boolean fill) {
        if (w <= 0 || h <= 0) return;
        if (fill) {
            for (int yy = y; yy < y + h; yy++) {
                for (int xx = x; xx < x + w; xx++) setPixel(xx, yy, gray);
            }
            return;
        }
        drawLine(x, y, x + w - 1, y, gray);
        drawLine(x, y + h - 1, x + w - 1, y + h - 1, gray);
        drawLine(x, y, x, y + h - 1, gray);
        drawLine(x + w - 1, y, x + w - 1, y + h - 1, gray);
    }

    /** Draw an outline rectangle at gray level 15. */
    public void drawRect(int x, int y, int w, int h) {
        drawRect(x, y, w, h, GRAY_MAX, false);
    }

    /**
     * Copy a 1-bit-per-pixel bitmap: 1 bits are drawn at {@code gray}, 0 bits are left unchanged.
     *
     * @param x    left column
     * @param y    top row
     * @param data row-major, MSB-first bitmap, rows padded to whole bytes
     * @param w    bitmap width in pixels
     * @param h    bitmap height in pixels
     * @param gray gray level for set bits
     * @throws IllegalArgumentException if data is shorter than the bitmap
     */
    public void blit(int x, int y, byte[] data, int w, int h, int gray) {
        int stride = (w + 7) / 8;
        if (w < 0 || h < 0 || data.length < stride * h) throw new IllegalArgumentException("bitmap data too short");
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                if ((data[j * stride + (i >> 3)] & (0x80 >> (i & 7))) != 0) setPixel(x + i, y + j, gray);
            }
        }
    }

    /**
     * Copy a 4-bit-per-pixel bitmap in RAM layout (two pixels per byte, low nibble first).
     *
     * @param x    left column
     * @param y    top row
     * @param data row-major bitmap, rows padded to whole bytes
     * @param w    bitmap width in pixels
     * @param h    bitmap height in pixels
     * @throws IllegalArgumentException if data is shorter than the bitmap
     */
    public void blitGray(int x, int y, byte[] data, int w, int h) {
        int stride = (w + 1) / 2;
        if (w < 0 || h < 0 || data.length < stride * h) throw new IllegalArgumentException("bitmap data too short");
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                setPixel(x + i, y + j, (data[j * stride + (i >> 1)] >> (4 * (i & 1))) & 0x0F);
            }
        }
    }

    /**
     * Write only a window of the framebuffer (x and w are widened to even values).
     *
     * @param x left column
     * @param y top row
     * @param w width in pixels
     * @param h height in pixels
     * @throws IOException if a transfer fails
     */
    public void showRegion(int x, int y, int w, int h) throws IOException {
        int x0 = Math.max(0, x) & ~1;
        int x1 = (Math.min(width, x + w) + 1) & ~1;
        int y0 = Math.max(0, y);
        int y1 = Math.min(height, y + h);
        if (x1 <= x0 || y1 <= y0) return;
        setWindow(x0 >> 1, (x1 >> 1) - 1, y0, y1 - 1);
        int n = (x1 - x0) / 2;
        byte[] out = new byte[n * (y1 - y0)];
        for (int r = y0; r < y1; r++) System.arraycopy(fb, r * rowBytes + (x0 >> 1), out, (r - y0) * n, n);
        bus.writeData(out, 0, out.length);
    }

    // ---- chip settings ---------------------------------------------------------------------

    /**
     * Set the segment current.
     *
     * @param value 0..255
     * @throws IOException if a transfer fails
     */
    public void setContrast(int value) throws IOException {
        command(CMD_CONTRAST, value & 0xFF);
    }

    /**
     * Switch the display on or off (RAM kept).
     *
     * @param on true for on (0xAF), false for off (0xAE)
     * @throws IOException if a transfer fails
     */
    public void setDisplay(boolean on) throws IOException {
        command(on ? CMD_DISPLAY_ON : CMD_DISPLAY_OFF);
    }

    /**
     * Display off and, when {@code deep}, the internal VDD regulator off (RAM kept but not accessible).
     *
     * @param deep true to also send {@code 0xAB 0x00}
     * @throws IOException if a transfer fails
     */
    public void sleep(boolean deep) throws IOException {
        command(CMD_DISPLAY_OFF);
        if (deep) {
            command(CMD_FUNCTION_A, 0x00);
            this.deep = true;
        }
    }

    /** Deep sleep. */
    public void sleep() throws IOException {
        sleep(true);
    }

    /**
     * Leave sleep: re-enable the VDD regulator if needed, display on, wait 200 ms.
     *
     * @throws IOException if a transfer fails
     */
    public void wake() throws IOException {
        if (deep) {
            command(CMD_FUNCTION_A, 0x01);
            deep = false;
            sleepMs(1);
        }
        command(CMD_DISPLAY_ON);
        sleepMs(200);
    }

    /**
     * Invert the gray levels (GS0 &lt;-&gt; GS15).
     *
     * @param on true for inverse (0xA7), false for normal (0xA4)
     * @throws IOException if a transfer fails
     */
    public void setInvert(boolean on) throws IOException {
        command(on ? 0xA7 : CMD_MODE_NORMAL);
    }

    /**
     * Test modes with the RAM kept.
     *
     * @param mode 0 normal, 1 all pixels GS15, 2 all pixels GS0
     * @throws IllegalArgumentException if mode is out of range
     * @throws IOException              if a transfer fails
     */
    public void setAllOn(int mode) throws IOException {
        if (mode < 0 || mode > 2) throw new IllegalArgumentException("mode must be 0..2");
        command(CMD_MODE_NORMAL + mode);
    }

    /**
     * Mirror the picture through the re-map register (the framebuffer is unchanged). Horizontal sets the column and
     * nibble remap bits together ({@code A[1:0] = 11}).
     *
     * @param horizontal true to mirror left-right
     * @param vertical   true to mirror top-bottom (COM remap {@code A[4]})
     * @throws IOException if a transfer fails
     */
    public void setFlip(boolean horizontal, boolean vertical) throws IOException {
        int r = remap & ~0x13;
        if (horizontal) r |= 0x03;
        if (vertical) r |= 0x10;
        setRemap(r);
    }

    /**
     * Write the raw re-map byte ({@code 0xA0}); the framebuffer layout assumes horizontal address increment.
     *
     * @param value re-map byte
     * @throws IOException if a transfer fails
     */
    public void setRemap(int value) throws IOException {
        remap = value & 0xFF;
        command(CMD_REMAP, remap);
    }

    /**
     * Set the display start line (hardware vertical scroll).
     *
     * @param line 0..127
     * @throws IOException if a transfer fails
     */
    public void setStartLine(int line) throws IOException {
        command(CMD_START_LINE, line & 0x7F);
    }

    /**
     * Set the vertical display offset.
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
     * @param ratio 16..128
     * @throws IllegalArgumentException if out of range
     * @throws IOException              if a transfer fails
     */
    public void setMultiplex(int ratio) throws IOException {
        if (ratio < 16 || ratio > 128) throw new IllegalArgumentException("ratio must be 16..128");
        command(CMD_MULTIPLEX, ratio - 1);
    }

    /**
     * Set the front clock divider and oscillator frequency.
     *
     * @param divide 1..16
     * @param osc    0..15 (higher = faster)
     * @throws IllegalArgumentException if out of range
     * @throws IOException              if a transfer fails
     */
    public void setClock(int divide, int osc) throws IOException {
        if (divide < 1 || divide > 16 || osc < 0 || osc > 15) throw new IllegalArgumentException("divide 1..16, osc 0..15");
        command(CMD_CLOCK, (osc << 4) | (divide - 1));
    }

    /**
     * Set the phase 1 / phase 2 lengths in DCLKs.
     *
     * @param phase1 1..15
     * @param phase2 1..15
     * @throws IllegalArgumentException if out of range
     * @throws IOException              if a transfer fails
     */
    public void setPhaseLength(int phase1, int phase2) throws IOException {
        if (phase1 < 1 || phase1 > 15 || phase2 < 1 || phase2 > 15) throw new IllegalArgumentException("phases must be 1..15");
        command(CMD_PHASE, (phase2 << 4) | phase1);
    }

    private void functionB() throws IOException {
        command(CMD_FUNCTION_B, 0x60 | (secondPrecharge ? 0x02 : 0) | (extVsl ? 0x01 : 0));
    }

    /**
     * Enable the second pre-charge and set its period.
     *
     * @param enable true to enable
     * @param period 1..15 DCLKs
     * @throws IllegalArgumentException if out of range
     * @throws IOException              if a transfer fails
     */
    public void setSecondPrecharge(boolean enable, int period) throws IOException {
        if (period < 1 || period > 15) throw new IllegalArgumentException("period must be 1..15");
        secondPrecharge = enable;
        functionB();
        command(CMD_PRECHARGE2, period);
    }

    /**
     * Set the pre-charge voltage level.
     *
     * @param value 0..8
     * @throws IllegalArgumentException if out of range
     * @throws IOException              if a transfer fails
     */
    public void setPrechargeVoltage(int value) throws IOException {
        if (value < 0 || value > 8) throw new IllegalArgumentException("value must be 0..8");
        command(CMD_PRECHARGE_V, value);
    }

    /**
     * Set the VCOMH deselect level.
     *
     * @param value 0..7
     * @throws IllegalArgumentException if out of range
     * @throws IOException              if a transfer fails
     */
    public void setVcomh(int value) throws IOException {
        if (value < 0 || value > 7) throw new IllegalArgumentException("value must be 0..7");
        command(CMD_VCOMH, value);
    }

    /**
     * Set the gray-scale table (GS1..GS15 pulse widths) or restore the linear table.
     *
     * @param widths 15 values 1..63, strictly increasing, or null for the linear default
     * @throws IllegalArgumentException if the table is invalid
     * @throws IOException              if a transfer fails
     */
    public void setGrayTable(int[] widths) throws IOException {
        if (widths == null) {
            command(CMD_GRAY_LINEAR);
            return;
        }
        if (widths.length != 15) throw new IllegalArgumentException("gray table needs 15 values");
        int prev = 0;
        int[] stream = new int[16];
        stream[0] = CMD_GRAY_TABLE;
        for (int i = 0; i < 15; i++) {
            if (widths[i] <= prev || widths[i] > 63) throw new IllegalArgumentException("gray table must be strictly increasing, 1..63");
            prev = widths[i];
            stream[i + 1] = widths[i];
        }
        command(stream);
    }

    /** Restore the linear gray-scale table. */
    public void setGrayTable() throws IOException {
        setGrayTable(null);
    }

    /**
     * Select the internal VDD regulator (needs VCI &gt; 2.6 V) or an external VDD.
     *
     * @param internal true for the internal regulator
     * @throws IOException if a transfer fails
     */
    public void setVddRegulator(boolean internal) throws IOException {
        command(CMD_FUNCTION_A, internal ? 1 : 0);
    }

    /**
     * Select an external VSL.
     *
     * @param external true for external VSL
     * @throws IOException if a transfer fails
     */
    public void setExternalVsl(boolean external) throws IOException {
        extVsl = external;
        functionB();
    }

    /**
     * Set the GPIO pins.
     *
     * @param mode 0 input disabled, 1 input enabled, 2 output low, 3 output high
     * @throws IllegalArgumentException if out of range
     * @throws IOException              if a transfer fails
     */
    public void setGpio(int mode) throws IOException {
        if (mode < 0 || mode > 3) throw new IllegalArgumentException("mode must be 0..3");
        command(CMD_GPIO, mode);
    }

    /**
     * Lock or unlock the command interface.
     *
     * @param lock true to lock (0x16), false to unlock (0x12)
     * @throws IOException if a transfer fails
     */
    public void setCommandLock(boolean lock) throws IOException {
        command(CMD_LOCK, lock ? 0x16 : 0x12);
    }

    /**
     * Configure the continuous horizontal scroll (one column per step); start it with {@link #scrollStart()}.
     *
     * @param right    true to scroll right, false for left
     * @param startRow first row, 0..127
     * @param endRow   last row, startRow..127
     * @param interval step interval code 0..7 (0 = 6 frames, 1 = 32, 2 = 64, 3 = 256, 4 = 3, 5 = 4, 6 = 5, 7 = 2 frames)
     * @param startCol first column byte, 0..63
     * @param endCol   last column byte, startCol..63
     * @throws IllegalArgumentException if interval is out of range
     * @throws IOException              if a transfer fails
     */
    public void setScrollHorizontal(boolean right, int startRow, int endRow, int interval, int startCol, int endCol)
            throws IOException {
        if (interval < 0 || interval > 7) throw new IllegalArgumentException("interval must be 0..7");
        command(right ? 0x26 : 0x27, 0x00, startRow, interval, endRow, startCol, endCol, 0x00);
    }

    /** Configure a horizontal scroll over all columns. */
    public void setScrollHorizontal(boolean right, int startRow, int endRow, int interval) throws IOException {
        setScrollHorizontal(right, startRow, endRow, interval, 0, 63);
    }

    /**
     * Activate the scroll ({@code 0x2F}).
     *
     * @throws IOException if a transfer fails
     */
    public void scrollStart() throws IOException {
        command(0x2F);
    }

    /**
     * Deactivate the scroll ({@code 0x2E}) and rewrite the RAM from the framebuffer.
     *
     * @throws IOException if a transfer fails
     */
    public void scrollStop() throws IOException {
        command(0x2E);
        show();
    }

    /**
     * Send raw bytes as one command stream.
     *
     * @param values command and argument bytes
     * @throws IOException if a transfer fails
     */
    public void sendCommand(int... values) throws IOException {
        command(values);
    }
}
