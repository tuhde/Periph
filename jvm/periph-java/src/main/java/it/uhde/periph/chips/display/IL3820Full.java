package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;
import java.util.Arrays;

/**
 * IL3820 black/white e-paper controller — full driver.
 *
 * <p>Extends {@link IL3820Minimal} with drawing helpers, RAM-window updates,
 * temperature (host value or external I2C sensor), the initial display stage,
 * mirroring and gate scan order, gate/source/VCOM voltages, frame timing,
 * non-overlap, border, soft start, a user waveform and a raw command.
 */
public class IL3820Full extends IL3820Minimal {

    /**
     * Construct a 240 x 320 driver with a 30 s BUSY timeout.
     *
     * @param connection display connection
     * @throws IOException if the bus fails or BUSY never goes low
     */
    public IL3820Full(DisplayConn connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver; see {@link IL3820Minimal#IL3820Minimal(DisplayConn, int, int, long)}.
     *
     * @param connection    display connection
     * @param width         pixels per row, 1..240
     * @param height        rows, 16..320
     * @param busyTimeoutMs limit for every BUSY wait, {@code <= 0} for no limit
     * @throws IOException if the bus fails or BUSY never goes low
     */
    public IL3820Full(DisplayConn connection, int width, int height, long busyTimeoutMs)
            throws IOException {
        super(connection, width, height, busyTimeoutMs);
    }

    // ---- framebuffer -------------------------------------------------------------------

    /**
     * Colour of one framebuffer pixel.
     *
     * @param x column
     * @param y row
     * @return {@link #BLACK} or {@link #WHITE} ({@code BLACK} when out of range)
     */
    public int getPixel(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) return BLACK;
        int index = y * rowBytes + (x >> 3);
        int mask = 0x80 >> (x & 7);
        return (fb[index] & mask) != 0 ? WHITE : BLACK;
    }

    /**
     * Bresenham line into the framebuffer.
     *
     * @param x0    start column
     * @param y0    start row
     * @param x1    end column
     * @param y1    end row
     * @param color {@link #BLACK} or {@link #WHITE}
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
     * @param color {@link #BLACK} or {@link #WHITE}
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
     * @param color {@link #BLACK} or {@link #WHITE}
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
     * Run the display update again from the current RAM. The RAM is not rewritten
     * for the update itself (the history buffer is synchronised afterwards, as in
     * {@link #show()}). After {@code sleep()} the RAM content is undefined: use
     * {@link #show()}.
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
     * @param enabled {@code true} sends {@code 0x1D} (load the temperature register
     *                from the sensor) instead of writing the temperature register;
     *                {@code false} (default) uses {@link #setTemperature(double)}
     */
    public void useExternalSensor(boolean enabled) {
        external = enabled;
    }

    /**
     * Include or skip the initial display stage of the update. The stage drives
     * every pixel to a fixed grey state first (a full-screen flash on most
     * panels). Skipping it gives a faster, differential update and needs a correct
     * history buffer (never after deep sleep or a power cycle).
     *
     * @param enabled {@code true} (default) includes it, {@code false} skips it
     */
    public void setInitialDisplay(boolean enabled) {
        initialDisplay = enabled;
    }

    /**
     * Display update control 1 ({@code 0x21}): initial update option and OLD-RAM bypass.
     *
     * @param option      initial update option 0..3 (A[1:0]; 1 = GS0 to GS1 is the power-on value)
     * @param bypass      {@code true} replaces the history buffer with a constant (A[7])
     * @param bypassValue the constant, 0 or 1 (A[4])
     * @throws IOException on a bus error
     */
    public void setInitialUpdate(int option, boolean bypass, int bypassValue) throws IOException {
        updateCtrl1 = (bypass ? 0x80 : 0) | ((bypassValue & 1) != 0 ? 0x10 : 0) | (option & 0x03);
        command(CMD_UPDATE_CTRL1, updateCtrl1);
    }

    /**
     * Hardware reset and initialisation (exit from deep sleep). The framebuffer,
     * temperature, flip, gate scan, initial update control and a user waveform are
     * kept (the waveform is sent again). The RAM is undefined afterwards: the next
     * {@link #show()} rewrites it.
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
     * Gate driving voltages VGH and VGL (command {@code 0x03}).
     *
     * @param vgh 15.0..22.0 V in 0.5 V steps (clamped)
     * @param vgl -15.0..-20.0 V in 0.5 V steps (clamped)
     * @throws IOException on a bus error
     */
    public void setGateVoltage(double vgh, double vgl) throws IOException {
        command(CMD_GATE_VOLTAGE, (steps((clamp(vgh, 15.0, 22.0) - 15.0) / 0.5) << 4)
                | steps((-clamp(vgl, -20.0, -15.0) - 15.0) / 0.5));
    }

    /**
     * Source driving voltage VSH = -VSL (command {@code 0x04}).
     *
     * @param volts 10.0..17.0 V in 0.5 V steps (clamped)
     * @throws IOException on a bus error
     */
    public void setSourceVoltage(double volts) throws IOException {
        command(CMD_SOURCE_VOLTAGE, steps((clamp(volts, 10.0, 17.0) - 10.0) / 0.5));
    }

    /**
     * VCOM register (command {@code 0x2C}), raw value; the datasheet gives no code table.
     *
     * @param code register byte
     * @throws IOException on a bus error
     */
    public void setVcom(int code) throws IOException {
        command(CMD_VCOM, code & 0xFF);
    }

    /**
     * Frame rate: dummy line period ({@code 0x3A}) and gate line width ({@code 0x3B}).
     *
     * @param dummyLines 0..127 (default 2)
     * @param gateWidth  0..15 (default 8 = 62 &micro;s)
     * @throws IOException on a bus error
     */
    public void setFrameTiming(int dummyLines, int gateWidth) throws IOException {
        command(CMD_DUMMY_LINE, dummyLines & 0x7F);
        command(CMD_GATE_WIDTH, gateWidth & 0x0F);
    }

    /**
     * Gate/source non-overlap period (command {@code 0x0B}).
     *
     * @param clocks oscillator clocks, even, 4..28 (clamped, default 10)
     * @throws IOException on a bus error
     */
    public void setNonOverlap(int clocks) throws IOException {
        command(CMD_NON_OVERLAP, Math.max(4, Math.min(28, clocks)) / 2);
    }

    /**
     * Border waveform control (command {@code 0x3C}).
     *
     * @param value raw register byte ({@code 0x33} after initialisation)
     * @throws IOException on a bus error
     */
    public void setBorder(int value) throws IOException {
        command(CMD_BORDER, value);
    }

    /**
     * Booster soft start (command {@code 0x0C}).
     *
     * @param a phase 1 setting (bit 7 = 1)
     * @param b phase 2 setting (bit 7 = 1)
     * @param c phase 3 setting (bit 7 = 1)
     * @throws IOException on a bus error
     */
    public void setSoftStart(int a, int b, int c) throws IOException {
        command(CMD_SOFT_START, a, b, c);
    }

    /**
     * Load a user waveform. Subsequent updates skip the temperature and LUT load
     * stages and run the clock / charge-pump / display sequence only;
     * {@link #useOtpWaveform()} returns to the OTP waveform. The waveform is sent
     * again after {@link #wake()}.
     *
     * @param lut 30 bytes (waveform setting bytes 0..29, command {@code 0x32}): 20
     *            voltage-select bytes followed by 10 phase-length bytes
     * @throws IllegalArgumentException for any other length
     * @throws IOException on a bus error
     */
    public void writeLut(byte[] lut) throws IOException {
        if (lut.length != 30) {
            throw new IllegalArgumentException("lut must be 30 bytes");
        }
        userLut = lut.clone();
        command(CMD_LUT, userLut);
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

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Round a non-negative step count half up. */
    private static int steps(double v) {
        return (int) (v + 0.5);
    }
}
