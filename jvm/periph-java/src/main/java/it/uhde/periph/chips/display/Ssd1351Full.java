package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;
import java.util.Arrays;

/**
 * SSD1351 128 x 128 RGB OLED controller — full driver.
 *
 * <p>Extends {@link Ssd1351Minimal} with software drawing into the framebuffer
 * (the chip has no drawing engine), partial transfers, per-colour and master
 * contrast, display mode, re-map / flip / colour order, start line, offset, MUX
 * ratio, clock, phase length, pre-charge, VCOMH, gray scale table, VSL source,
 * VDD regulator, GPIO, command lock, hardware horizontal scrolling and sleep.
 */
public class Ssd1351Full extends Ssd1351Minimal {

    public static final int MODE_OFF = 0;
    public static final int MODE_ON = 1;
    public static final int MODE_NORMAL = 2;
    public static final int MODE_INVERSE = 3;

    /**
     * Construct the 128 x 128 driver with the default re-map {@code 0x44}.
     *
     * @param connection display connection (no BUSY pin)
     * @throws IOException if the bus fails
     */
    public Ssd1351Full(DisplayConn connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver; see {@link Ssd1351Minimal#Ssd1351Minimal(DisplayConn, int, int, int)}.
     *
     * @param connection display connection (no BUSY pin)
     * @param width      visible columns 1..128
     * @param height     visible rows 16..128
     * @param remap      re-map / colour depth byte
     * @throws IOException if the bus fails
     */
    public Ssd1351Full(DisplayConn connection, int width, int height, int remap) throws IOException {
        super(connection, width, height, remap);
    }

    // ---- framebuffer ------------------------------------------------------

    /**
     * RGB565 colour of one framebuffer pixel.
     *
     * @param x column
     * @param y row
     * @return the colour, 0 when out of range
     */
    public int getPixel(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) return 0;
        int i = (y * width + x) * 2;
        return ((fb[i] & 0xFF) << 8) | (fb[i + 1] & 0xFF);
    }

    /**
     * Set the whole framebuffer to one colour (same as {@link #clear(int)}).
     *
     * @param color RGB565 colour
     */
    public void fill(int color) { clear(color); }

    /**
     * Bresenham line into the framebuffer.
     *
     * @param x0    start column
     * @param y0    start row
     * @param x1    end column
     * @param y1    end row
     * @param color RGB565 colour
     */
    public void drawLine(int x0, int y0, int x1, int y1, int color) {
        int dx = Math.abs(x1 - x0);
        int dy = -Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx + dy;
        while (true) {
            setPixel(x0, y0, color);
            if (x0 == x1 && y0 == y1) break;
            int e2 = 2 * err;
            if (e2 >= dy) { err += dy; x0 += sx; }
            if (e2 <= dx) { err += dx; y0 += sy; }
        }
    }

    /**
     * Rectangle outline or filled rectangle into the framebuffer.
     *
     * @param x     left column
     * @param y     top row
     * @param w     width in pixels
     * @param h     height in pixels
     * @param color RGB565 colour
     * @param fill  fill the rectangle
     */
    public void drawRect(int x, int y, int w, int h, int color, boolean fill) {
        if (w <= 0 || h <= 0) return;
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                if (fill || i == 0 || j == 0 || i == w - 1 || j == h - 1) setPixel(x + i, y + j, color);
            }
        }
    }

    /**
     * Copy an RGB565 bitmap into the framebuffer.
     *
     * @param x    left column
     * @param y    top row
     * @param data two bytes per pixel (high byte first), row-major, w x h pixels
     * @param w    bitmap width in pixels
     * @param h    bitmap height in pixels
     */
    public void blit(int x, int y, byte[] data, int w, int h) {
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                int k = (j * w + i) * 2;
                if (k + 1 < data.length) setPixel(x + i, y + j, ((data[k] & 0xFF) << 8) | (data[k + 1] & 0xFF));
            }
        }
    }

    /**
     * Send only a rectangle of the framebuffer (one window, one Write RAM: the
     * first row with the {@code 0x5C} command, the following rows as data).
     * The region is clipped to the panel.
     *
     * @param x left column
     * @param y top row
     * @param w width in pixels
     * @param h height in pixels
     * @throws IOException if the bus fails
     */
    public void showRegion(int x, int y, int w, int h) throws IOException {
        if (x < 0) { w += x; x = 0; }
        if (y < 0) { h += y; y = 0; }
        w = Math.min(w, width - x);
        h = Math.min(h, height - y);
        if (w <= 0 || h <= 0) return;
        window(x, y, x + w - 1, y + h - 1);
        for (int j = 0; j < h; j++) {
            int start = ((y + j) * width + x) * 2;
            byte[] row = Arrays.copyOfRange(fb, start, start + w * 2);
            if (j == 0) connection.sendCommand(CMD_WRITE_RAM, row);
            else connection.sendData(row);
        }
    }

    // ---- settings ---------------------------------------------------------

    /**
     * Contrast currents of colour channels A, B, C ({@code 0xC1}).
     *
     * @param a channel A 0..255
     * @param b channel B 0..255
     * @param c channel C 0..255
     * @throws IOException if the bus fails
     */
    public void setContrast(int a, int b, int c) throws IOException { cmd(CMD_CONTRAST, a, b, c); }

    /**
     * Master contrast ({@code 0xC7}), n/16.
     *
     * @param n 1..16 (clamped)
     * @throws IOException if the bus fails
     */
    public void setMasterContrast(int n) throws IOException { cmd(CMD_MASTER, Math.min(16, Math.max(1, n)) - 1); }

    /**
     * Display mode.
     *
     * @param mode {@link #MODE_OFF} ({@code 0xA4}), {@link #MODE_ON}, {@link #MODE_NORMAL} or {@link #MODE_INVERSE}
     * @throws IOException if the bus fails
     */
    public void setDisplayMode(int mode) throws IOException { cmd(0xA4 + (mode & 3)); }

    /**
     * Raw re-map and colour depth byte ({@code 0xA0}).
     *
     * @param value the byte
     * @throws IOException if the bus fails
     */
    public void setRemap(int value) throws IOException {
        remap = value & 0xFF;
        cmd(CMD_REMAP, remap);
    }

    /**
     * Mirror horizontally (column remap, bit 1) and/or vertically (COM scan reverse, bit 4).
     *
     * @param horizontal mirror columns
     * @param vertical   mirror rows
     * @throws IOException if the bus fails
     */
    public void setFlip(boolean horizontal, boolean vertical) throws IOException {
        int r = remap & ~0x12;
        if (horizontal) r |= 0x02;
        if (vertical) r |= 0x10;
        setRemap(r);
    }

    /**
     * Colour sequence (re-map bit 2).
     *
     * @param bgr true = C-B-A (RGB565 words on RGB panels), false = A-B-C
     * @throws IOException if the bus fails
     */
    public void setColorOrder(boolean bgr) throws IOException {
        int r = remap & ~0x04;
        if (bgr) r |= 0x04;
        setRemap(r);
    }

    /**
     * RAM row shown at COM0 ({@code 0xA1}): hardware vertical scroll.
     *
     * @param line 0..127
     * @throws IOException if the bus fails
     */
    public void setStartLine(int line) throws IOException { cmd(CMD_START_LINE, line & 0x7F); }

    /**
     * Vertical shift by COM ({@code 0xA2}).
     *
     * @param offset 0..127
     * @throws IOException if the bus fails
     */
    public void setDisplayOffset(int offset) throws IOException { cmd(CMD_OFFSET, offset & 0x7F); }

    /**
     * Multiplex ratio ({@code 0xCA}).
     *
     * @param ratio 16..128 (clamped)
     * @throws IOException if the bus fails
     */
    public void setMultiplex(int ratio) throws IOException { cmd(CMD_MUX, Math.min(128, Math.max(16, ratio)) - 1); }

    /**
     * Clock divider and oscillator frequency ({@code 0xB3}).
     *
     * @param divideCode divide by 2^code, 0..10
     * @param osc        oscillator setting 0..15
     * @throws IOException if the bus fails
     */
    public void setClock(int divideCode, int osc) throws IOException {
        cmd(CMD_CLOCK, ((osc & 0x0F) << 4) | (divideCode & 0x0F));
    }

    /**
     * Phase 1 and phase 2 lengths ({@code 0xB1}).
     *
     * @param phase1 code 2..15
     * @param phase2 code 3..15
     * @throws IOException if the bus fails
     */
    public void setPhaseLength(int phase1, int phase2) throws IOException {
        cmd(CMD_PHASE, ((phase2 & 0x0F) << 4) | (phase1 & 0x0F));
    }

    /**
     * Second pre-charge period ({@code 0xB6}).
     *
     * @param period 1..15 DCLK
     * @throws IOException if the bus fails
     */
    public void setSecondPrecharge(int period) throws IOException { cmd(CMD_PRECHARGE2, period & 0x0F); }

    /**
     * Pre-charge voltage ({@code 0xBB}).
     *
     * @param value 0..31
     * @throws IOException if the bus fails
     */
    public void setPrechargeVoltage(int value) throws IOException { cmd(CMD_PRECHARGE_V, value & 0x1F); }

    /**
     * VCOMH voltage ({@code 0xBE}).
     *
     * @param value 0..7
     * @throws IOException if the bus fails
     */
    public void setVcomh(int value) throws IOException { cmd(CMD_VCOMH, value & 0x07); }

    /**
     * Set the 63-entry gray scale table ({@code 0xB8}); {@code null} restores the linear table ({@code 0xB9}).
     *
     * @param settings 63 values 0..180, each more than 1 above the previous one, or null
     * @throws IOException              if the bus fails
     * @throws IllegalArgumentException if the table violates the rules
     */
    public void setGrayTable(int[] settings) throws IOException {
        if (settings == null) {
            cmd(CMD_GRAY_LINEAR);
            return;
        }
        if (settings.length != 63) throw new IllegalArgumentException("the gray table needs 63 values");
        for (int i = 0; i < 63; i++) {
            if (settings[i] < 0 || settings[i] > 180 || (i > 0 && settings[i] <= settings[i - 1] + 1)) {
                throw new IllegalArgumentException("gray table values must be 0..180 and increase by more than 1");
            }
        }
        cmd(CMD_GRAY_TABLE, settings);
    }

    /**
     * Segment low voltage source ({@code 0xB4}).
     *
     * @param internal true = internal, false = external (reset)
     * @throws IOException if the bus fails
     */
    public void setVsl(boolean internal) throws IOException { cmd(CMD_VSL, internal ? 0xA2 : 0xA0, 0xB5, 0x55); }

    /**
     * Internal VDD regulator ({@code 0xAB}).
     *
     * @param internal true = enabled (reset), false = external VDD
     * @throws IOException if the bus fails
     */
    public void setVddRegulator(boolean internal) throws IOException { cmd(CMD_FUNCTION, internal ? 1 : 0); }

    /**
     * GPIO0 and GPIO1 modes ({@code 0xB5}).
     *
     * @param gpio0 0..3
     * @param gpio1 0..3
     * @throws IOException if the bus fails
     */
    public void setGpio(int gpio0, int gpio1) throws IOException { cmd(CMD_GPIO, (gpio0 & 3) | ((gpio1 & 3) << 2)); }

    /**
     * Command lock ({@code 0xFD}).
     *
     * @param lock true = lock (everything but 0xFD ignored), false = unlock
     * @throws IOException if the bus fails
     */
    public void setCommandLock(boolean lock) throws IOException { cmd(CMD_LOCK, lock ? 0x16 : 0x12); }

    // ---- scrolling and power ----------------------------------------------

    /**
     * Set up horizontal scrolling ({@code 0x96}); start it with {@link #scrollStart()}.
     *
     * @param right    true scrolls toward SEG127, false toward SEG0
     * @param columns  columns per step 1..127
     * @param startRow first scrolled row
     * @param rows     number of scrolled rows (startRow + rows &lt;= 128)
     * @param interval 1 = normal, 2 = slow, 3 = slowest (0 is a test mode)
     * @throws IOException if the bus fails
     */
    public void scrollHorizontal(boolean right, int columns, int startRow, int rows, int interval) throws IOException {
        cmd(CMD_SCROLL_SETUP, (columns & 0x7F) | (right ? 0 : 0x80), startRow & 0x7F, rows & 0xFF, 0x00, interval & 3);
    }

    /**
     * Start the scroll configured with {@link #scrollHorizontal} ({@code 0x9F}).
     *
     * @throws IOException if the bus fails
     */
    public void scrollStart() throws IOException { cmd(CMD_SCROLL_START); }

    /**
     * Stop scrolling ({@code 0x9E}) and rewrite the RAM from the framebuffer, as the datasheet requires.
     *
     * @throws IOException if the bus fails
     */
    public void scrollStop() throws IOException {
        cmd(CMD_SCROLL_STOP);
        show();
    }

    /**
     * Enter sleep ({@code 0xAE}); with {@code deep} also disable the internal VDD regulator ({@code 0xAB}).
     *
     * @param deep true to switch the internal regulator off as well
     * @throws IOException if the bus fails
     */
    public void sleep(boolean deep) throws IOException {
        cmd(CMD_DISPLAY_OFF);
        if (deep) {
            cmd(CMD_FUNCTION, 0);
            this.deep = true;
        }
    }

    /**
     * Enter shallow sleep.
     *
     * @throws IOException if the bus fails
     */
    public void sleep() throws IOException { sleep(false); }

    /**
     * Leave sleep: re-enable the regulator if deep-slept (1 ms), display on, 200 ms wait.
     *
     * @throws IOException if the bus fails
     */
    public void wake() throws IOException {
        if (deep) {
            cmd(CMD_FUNCTION, 1);
            connection.delay(1);
            deep = false;
        }
        cmd(CMD_DISPLAY_ON);
        connection.delay(200);
    }

    /**
     * Send any command with parameters (parameters with D/C# high).
     *
     * @param command the command byte
     * @param params  parameter bytes
     * @throws IOException if the bus fails
     */
    public void sendCommand(int command, int... params) throws IOException { cmd(command, params); }
}
