package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;
import java.util.Arrays;

/**
 * SSD1675A / IL3897 black/white/red e-paper controller — full driver.
 *
 * <p>Extends {@link SSD1675AMinimal} with drawing helpers, RAM-window updates,
 * temperature (host value or external I2C sensor), mirroring and gate scan
 * order, gate/source/VCOM voltages, frame timing, border, soft start, a user
 * waveform and a raw command.
 */
public class SSD1675AFull extends SSD1675AMinimal {

    /**
     * Construct a 160 x 296 driver with a 30 s BUSY timeout.
     *
     * @param connection display connection
     * @throws IOException if the bus fails or BUSY never goes low
     */
    public SSD1675AFull(DisplayConn connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver; see {@link SSD1675AMinimal#SSD1675AMinimal(DisplayConn, int, int, long)}.
     *
     * @param connection    display connection
     * @param width         pixels per row, 1..160
     * @param height        rows, 16..296
     * @param busyTimeoutMs limit for every BUSY wait, {@code <= 0} for no limit
     * @throws IOException if the bus fails or BUSY never goes low
     */
    public SSD1675AFull(DisplayConn connection, int width, int height, long busyTimeoutMs)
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
     * Set the temperature that selects the OTP waveform. The chip has no
     * temperature sensor: the value is written to the temperature register
     * ({@code 0x1A}) before every OTP-waveform update. Nothing is sent now.
     *
     * @param celsius -128.0..127.9375 &deg;C (clamped), default 25.0
     */
    public void setTemperature(double celsius) {
        temperature = clamp(celsius, -128.0, 127.9375);
    }

    /**
     * Load the temperature from an I2C sensor on TSCL/TSDA.
     *
     * @param enabled {@code true} uses update sequence {@code 0xB0} instead of the
     *                temperature register; {@code false} (default) uses
     *                {@link #setTemperature(double)}
     */
    public void useExternalSensor(boolean enabled) {
        external = enabled;
    }

    /**
     * Hardware reset and initialisation (exit from deep sleep). Framebuffers,
     * temperature, flip, gate scan and a user waveform are kept
     * (the waveform is sent again).
     *
     * @throws IOException on a bus error or BUSY timeout
     */
    public void wake() throws IOException {
        wakeUp();
    }

    /**
     * Enter deep sleep.
     *
     * @param retainRam {@code true} selects mode 1 (RAM retained), {@code false} mode 2
     * @throws IOException on a bus error
     */
    public void sleep(boolean retainRam) throws IOException {
        deepSleep(retainRam ? 0x01 : 0x03);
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
     * Gate scan order and direction (driver output control B[2:0]).
     *
     * @param gd first output gate line
     * @param sm interlaced scan order
     * @param tb scan from the last gate line to the first
     * @param start first scanned gate line (command {@code 0x0F}), 0 by default
     * @throws IOException on a bus error
     */
    public void setGateScan(boolean gd, boolean sm, boolean tb, int start) throws IOException {
        gateScan = (gd ? 0x04 : 0) | (sm ? 0x02 : 0) | (tb ? 0x01 : 0);
        gateStart = Math.max(0, Math.min(height - 1, start));
        writeDriverOutput();
        if (gateStart == 0) command(CMD_GATE_START, 0, 0);
    }

    /**
     * Gate scan order with the first scanned gate line at 0.
     *
     * @param gd first output gate line
     * @param sm interlaced scan order
     * @param tb scan from the last gate line to the first
     * @throws IOException on a bus error
     */
    public void setGateScan(boolean gd, boolean sm, boolean tb) throws IOException {
        setGateScan(gd, sm, tb, 0);
    }

    /**
     * Gate driving voltage VGH.
     *
     * @param volts 10.0..21.0 V in 0.5 V steps (clamped)
     * @throws IOException on a bus error
     */
    public void setGateVoltage(double volts) throws IOException {
        command(CMD_GATE_VOLTAGE, 3 + steps((clamp(volts, 10.0, 21.0) - 10.0) / 0.5));
    }

    /**
     * Source driving voltages.
     *
     * @param vsh1 2.4..18.0 V (0.1 V steps up to 8.8 V, 0.2 V from 9.0 V)
     * @param vsh2 2.4..18.0 V, same steps
     * @param vsl  -9.0..-18.0 V in 0.5 V steps (clamped)
     * @throws IOException on a bus error
     */
    public void setSourceVoltage(double vsh1, double vsh2, double vsl) throws IOException {
        int vslCode = 0x1A + 2 * steps((-9.0 - clamp(vsl, -18.0, -9.0)) / 0.5);
        command(CMD_SOURCE_VOLTAGE, vshCode(vsh1), vshCode(vsh2), vslCode);
    }

    /**
     * VCOM voltage.
     *
     * @param volts -0.2..-3.0 V; the nearest entry of the datasheet table is used
     * @throws IOException on a bus error
     */
    public void setVcom(double volts) throws IOException {
        command(CMD_VCOM, VCOM_CODES[steps((-0.2 - clamp(volts, -3.0, -0.2)) / 0.1)]);
    }

    /**
     * Frame rate: dummy line period ({@code 0x3A}) and gate line width ({@code 0x3B}).
     *
     * @param dummyLines 0..127 (default 48)
     * @param gateWidth  0..15 (default 10; 50 Hz with 48 dummy lines at 296 lines)
     * @throws IOException on a bus error
     */
    public void setFrameTiming(int dummyLines, int gateWidth) throws IOException {
        command(CMD_DUMMY_LINE, dummyLines & 0x7F);
        command(CMD_GATE_WIDTH, gateWidth & 0x0F);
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
     * Booster soft start (command {@code 0x0C}).
     *
     * @param a phase 1 setting
     * @param b phase 2 setting
     * @param c phase 3 setting
     * @param d phase durations
     * @throws IOException on a bus error
     */
    public void setSoftStart(int a, int b, int c, int d) throws IOException {
        command(CMD_SOFT_START, a, b, c, d);
    }

    /**
     * Load a user waveform. Subsequent updates skip the OTP waveform load and run
     * the display sequence only; {@link #useOtpWaveform()} returns to the OTP
     * waveform. The waveform is sent again after {@link #wake()}.
     *
     * @param lut 70 bytes (waveform setting bytes 0..69, command {@code 0x32}), or 76
     *            bytes, where the last six set VGH ({@code 0x03}), VSH1, VSH2 and VSL
     *            ({@code 0x04}), the dummy line period ({@code 0x3A}) and the gate line
     *            width ({@code 0x3B})
     * @throws IllegalArgumentException for any other length
     * @throws IOException on a bus error
     */
    public void writeLut(byte[] lut) throws IOException {
        if (lut.length != 70 && lut.length != 76) {
            throw new IllegalArgumentException("lut must be 70 or 76 bytes");
        }
        userLut = lut.clone();
        sendLut(userLut);
    }

    /** Return to the OTP waveform selected by the temperature. */
    public void useOtpWaveform() {
        userLut = null;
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

    /** VCOM register codes for -0.2 V (index 0) to -3.0 V (index 28) in 0.1 V steps. */
    private static final int[] VCOM_CODES = {
        0x08, 0x0B, 0x10, 0x14, 0x17, 0x1B, 0x20, 0x24, 0x28, 0x2C, 0x2F, 0x34, 0x37, 0x3C, 0x40,
        0x44, 0x48, 0x4B, 0x50, 0x54, 0x58, 0x5B, 0x5F, 0x64, 0x68, 0x6C, 0x6F, 0x73, 0x78};

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Round a non-negative step count half up. */
    private static int steps(double v) {
        return (int) (v + 0.5);
    }

    private static int vshCode(double volts) {
        double v = clamp(volts, 2.4, 18.0);
        if (v < 8.9) return 0x8E + steps((Math.min(v, 8.8) - 2.4) / 0.1);
        return 0x23 + steps((Math.max(v, 9.0) - 9.0) / 0.2);
    }
}
