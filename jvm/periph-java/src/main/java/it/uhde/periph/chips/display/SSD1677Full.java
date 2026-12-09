package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;
import java.util.Arrays;

/**
 * SSD1677 black/white/red e-paper controller — full driver.
 *
 * <p>Extends {@link SSD1677Minimal} with drawing helpers, RAM-window updates,
 * update mode, mirroring and gate scan order, gate/source/VCOM voltages, border,
 * soft start, temperature sensor, a user waveform and a raw command.
 */
public class SSD1677Full extends SSD1677Minimal {

    /**
     * Construct an 800 x 480 driver with a 60 s BUSY timeout.
     *
     * @param connection display connection
     * @throws IOException if the bus fails or BUSY never goes low
     */
    public SSD1677Full(DisplayConn connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver; see {@link SSD1677Minimal#SSD1677Minimal(DisplayConn, int, int, long)}.
     *
     * @param connection    display connection
     * @param width         pixels per row, a multiple of 8, 8..960
     * @param height        rows, 1..680
     * @param busyTimeoutMs limit for every BUSY wait, {@code <= 0} for no limit
     * @throws IOException if the bus fails or BUSY never goes low
     */
    public SSD1677Full(DisplayConn connection, int width, int height, long busyTimeoutMs)
            throws IOException {
        super(connection, width, height, busyTimeoutMs);
    }

    // ---- framebuffer -------------------------------------------------------------------

    /**
     * Colour of one framebuffer pixel.
     *
     * @param x column
     * @param y row
     * @return {@link #BLACK}, {@link #WHITE} or {@link #RED} ({@code BLACK} when out of range)
     */
    public int getPixel(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) return BLACK;
        int index = y * rowBytes + (x >> 3);
        int mask = 0x80 >> (x & 7);
        if (red != null && (red[index] & mask) != 0) return RED;
        return (bw[index] & mask) != 0 ? WHITE : BLACK;
    }

    /**
     * Bresenham line into the framebuffer.
     *
     * @param x0    start column
     * @param y0    start row
     * @param x1    end column
     * @param y1    end row
     * @param color {@link #BLACK}, {@link #WHITE} or {@link #RED}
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
     * @param color {@link #BLACK}, {@link #WHITE} or {@link #RED}
     * @param fill  {@code true} fills the rectangle
     */
    public void drawRect(int x, int y, int w, int h, int color, boolean fill) {
        if (w <= 0 || h <= 0) return;
        if (fill) {
            for (int j = 0; j < h; j++) {
                for (int i = 0; i < w; i++) setPixel(x + i, y + j, color);
            }
            return;
        }
        drawLine(x, y, x + w - 1, y, color);
        drawLine(x, y + h - 1, x + w - 1, y + h - 1, color);
        drawLine(x, y, x, y + h - 1, color);
        drawLine(x + w - 1, y, x + w - 1, y + h - 1, color);
    }

    /**
     * Copy a 1-bit-per-pixel bitmap (row-major, MSB-first, rows padded to
     * whole bytes) into the framebuffer. Set bits are drawn in {@code color},
     * clear bits leave the framebuffer unchanged.
     *
     * @param x     left column
     * @param y     top row
     * @param data  bitmap bytes
     * @param w     bitmap width in pixels
     * @param h     bitmap height in pixels
     * @param color {@link #BLACK}, {@link #WHITE} or {@link #RED}
     */
    public void blit(int x, int y, byte[] data, int w, int h, int color) {
        if (w <= 0 || h <= 0) return;
        int rb = (w + 7) / 8;
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                if ((data[j * rb + (i >> 3)] & (0x80 >> (i & 7))) != 0) setPixel(x + i, y + j, color);
            }
        }
    }

    // ---- updates ------------------------------------------------------------------------

    /**
     * Write only the RAM window covering a region, then run a full update. x and w
     * are widened to whole 8-pixel columns and the region is clipped to the panel.
     * Saves SPI time, not refresh time; call {@link #show()} once first.
     *
     * @param x left column
     * @param y top row
     * @param w width in pixels
     * @param h height in pixels
     * @throws IllegalArgumentException if the region is empty or outside the panel
     * @throws IOException on a bus error or BUSY timeout
     */
    public void showRegion(int x, int y, int w, int h) throws IOException {
        if (w <= 0 || h <= 0) throw new IllegalArgumentException("empty window");
        if (x < 0) { w += x; x = 0; }
        if (y < 0) { h += y; y = 0; }
        if (x >= width || y >= height || w <= 0 || h <= 0) {
            throw new IllegalArgumentException("window outside the panel");
        }
        int bx0 = x >> 3;
        int bx1 = Math.min(x + w - 1, width - 1) >> 3;
        int y1 = Math.min(y + h - 1, height - 1);
        if (asleep) wakeUp();
        setWindow(bx0, bx1, y, y1);
        writeWindow(bx0, bx1, y, y1);
        setWindow(0, rowBytes - 1, 0, height - 1);
        update();
    }

    /**
     * Run the display update again from the current RAM without writing it. After
     * {@code sleep(false)} the RAM content is undefined: use {@link #show()}.
     *
     * @throws IOException on a bus error or BUSY timeout
     */
    public void refresh() throws IOException {
        if (asleep) wakeUp();
        update();
    }

    /**
     * Select the waveform kind of subsequent updates.
     *
     * @param updateMode {@link #MODE_COLOR} (default) or {@link #MODE_BW}
     */
    public void setUpdateMode(int updateMode) {
        mode = updateMode == MODE_BW ? MODE_BW : MODE_COLOR;
    }

    /**
     * Hardware reset and initialisation (exit from deep sleep). Framebuffers,
     * update mode, flip and gate scan order are kept.
     *
     * @throws IOException on a bus error or BUSY timeout
     */
    public void wake() throws IOException {
        wakeUp();
    }

    /**
     * Wait for BUSY to go low with the constructor's timeout.
     *
     * @throws IOException if BUSY stays high longer than the timeout
     */
    public void waitBusy() throws IOException {
        waitReady(busyTimeoutMs);
    }

    /**
     * Wait for BUSY to go low.
     *
     * @param timeoutMs limit in milliseconds, {@code <= 0} for no limit
     * @throws IOException if BUSY stays high longer than the limit
     */
    public void waitBusy(long timeoutMs) throws IOException {
        waitReady(timeoutMs);
    }

    // ---- settings -----------------------------------------------------------------------

    /**
     * Mirror the picture from the next {@link #show()} on; the framebuffer is unchanged.
     *
     * @param horizontal mirror left/right
     * @param vertical   mirror top/bottom
     * @throws IOException on a bus error
     */
    public void setFlip(boolean horizontal, boolean vertical) throws IOException {
        flipH = horizontal;
        flipV = vertical;
        writeDataEntry();
        setWindow(0, rowBytes - 1, 0, height - 1);
        setCounters(0, 0);
    }

    /**
     * Gate scan order (driver output control B[2:0]; TB is always 0).
     *
     * @param gd first output gate line
     * @param sm interlaced scan order
     * @throws IOException on a bus error
     */
    public void setGateScan(boolean gd, boolean sm) throws IOException {
        gateScan = (gd ? 0x04 : 0) | (sm ? 0x02 : 0);
        writeDriverOutput();
    }

    /**
     * Gate driving voltage VGH.
     *
     * @param volts 12.0..20.0 V in 0.5 V steps (clamped)
     * @throws IOException on a bus error
     */
    public void setGateVoltage(double volts) throws IOException {
        command(CMD_GATE_VOLTAGE, 0x07 + steps((clamp(volts, 12.0, 20.0) - 12.0) / 0.5));
    }

    /**
     * Source driving voltages.
     *
     * @param vsh1 9.0..17.0 V in 0.2 V steps (clamped), &gt;= vsh2
     * @param vsh2 2.4..17.0 V (0.1 V steps up to 8.8 V, 0.2 V from 9.0 V)
     * @param vsl  -9.0..-17.0 V in 0.5 V steps (clamped)
     * @throws IllegalArgumentException if vsh1 is lower than vsh2
     * @throws IOException on a bus error
     */
    public void setSourceVoltage(double vsh1, double vsh2, double vsl) throws IOException {
        if (vsh1 < vsh2) throw new IllegalArgumentException("vsh1 must not be lower than vsh2");
        int vslCode = 0x1A + 2 * steps((-9.0 - clamp(vsl, -17.0, -9.0)) / 0.5);
        int vsh1Code = 0x23 + steps((clamp(vsh1, 9.0, 17.0) - 9.0) / 0.2);
        command(CMD_SOURCE_VOLTAGE, vsh1Code, vshCode(vsh2), vslCode);
    }

    /**
     * VCOM voltage.
     *
     * @param volts -0.2..-4.0 V in 0.1 V steps (clamped)
     * @throws IOException on a bus error
     */
    public void setVcom(double volts) throws IOException {
        command(CMD_VCOM, 0x08 + 4 * steps((-0.2 - clamp(volts, -4.0, -0.2)) / 0.1));
    }

    /**
     * Border waveform control (command {@code 0x3C}).
     *
     * @param value raw register byte ({@code 0x05} after initialisation)
     * @throws IOException on a bus error
     */
    public void setBorder(int value) throws IOException {
        command(CMD_BORDER, value);
    }

    /**
     * Booster soft start (command {@code 0x0C}, five bytes).
     *
     * @param a first byte ({@code 0xAE} after initialisation)
     * @param b second byte ({@code 0xC7})
     * @param c third byte ({@code 0xC3})
     * @param d fourth byte ({@code 0xC0})
     * @param e fifth byte ({@code 0x40} level 1, {@code 0x80} level 2)
     * @throws IOException on a bus error
     */
    public void setSoftStart(int a, int b, int c, int d, int e) throws IOException {
        command(CMD_SOFT_START, a, b, c, d, e);
    }

    /**
     * Select the temperature sensor used for the waveform lookup.
     *
     * @param internal {@code true} for the on-chip sensor, {@code false} for an external I2C sensor
     * @throws IOException on a bus error
     */
    public void setTemperatureSensor(boolean internal) throws IOException {
        command(CMD_TEMP_SENSOR, internal ? 0x80 : 0x48);
    }

    /**
     * Write the temperature register (12 bit, 1/16 &deg;C).
     *
     * @param celsius -128.0..127.9375 &deg;C (clamped)
     * @throws IOException on a bus error
     */
    public void writeTemperature(double celsius) throws IOException {
        int value = ((int) (clamp(celsius, -128.0, 127.9375) * 16 + 2048.5) - 2048) & 0xFFF;
        command(CMD_WRITE_TEMP, (value >> 4) & 0xFF, (value & 0x0F) << 4);
    }

    /**
     * Load a user waveform. Subsequent updates use the display-only sequence
     * ({@code 0xC7} / {@code 0xCF}), which keeps it; {@link #wake()} returns to the
     * OTP waveform.
     *
     * @param lut 105 bytes, or 110 where the last five set VGH, VSH1, VSH2,
     *            VSL and VCOM
     * @throws IllegalArgumentException for any other length
     * @throws IOException on a bus error
     */
    public void writeLut(byte[] lut) throws IOException {
        if (lut.length != 105 && lut.length != 110) {
            throw new IllegalArgumentException("lut must be 105 or 110 bytes");
        }
        command(CMD_LUT, Arrays.copyOfRange(lut, 0, 105));
        if (lut.length == 110) {
            command(CMD_GATE_VOLTAGE, Arrays.copyOfRange(lut, 105, 106));
            command(CMD_SOURCE_VOLTAGE, Arrays.copyOfRange(lut, 106, 109));
            command(CMD_VCOM, Arrays.copyOfRange(lut, 109, 110));
        }
        userLut = true;
    }

    /**
     * Send a raw command and parameters (escape hatch); no BUSY wait.
     *
     * @param cmd  command byte
     * @param data parameter bytes; may be empty
     * @throws IOException on a bus error
     */
    public void sendCommand(int cmd, byte[] data) throws IOException {
        command(cmd, data);
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Round a non-negative step count half up. */
    private static int steps(double v) {
        return (int) (v + 0.5);
    }

    private static int vshCode(double volts) {
        double v = clamp(volts, 2.4, 17.0);
        if (v < 8.9) return 0x8E + steps((Math.min(v, 8.8) - 2.4) / 0.1);
        return 0x23 + steps((Math.max(v, 9.0) - 9.0) / 0.2);
    }
}
