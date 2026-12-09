package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;

/**
 * IL91874 black/white e-paper controller — full driver.
 *
 * <p>Extends {@link Il91874Minimal} with drawing helpers, the partial-window
 * update ({@code PDTM1} / {@code PDTM2} / {@code PDRF}), pixel mode / scan
 * direction, power, VCOM and power-off settings, oscillator, user LUTs and the
 * read commands (status, temperature, revision, VCOM, low power, OTP).
 *
 * <p>Register layouts follow the IL91874 datasheet; see
 * {@code specs/display/il91874.md}. The {@code read*} methods need a half-duplex wire mode; with a SIMPLEX
 * connection they throw {@link UnsupportedOperationException}.
 */
public class Il91874Full extends Il91874Minimal {

    /**
     * Construct a 320 x 300 driver with a 30 s BUSY_N timeout.
     *
     * @param connection display connection
     * @throws IOException if the bus fails or BUSY_N never goes high
     */
    public Il91874Full(DisplayConn connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver; see {@link Il91874Minimal#Il91874Minimal(DisplayConn, int, int, long)}.
     *
     * @param connection    display connection
     * @param width         pixels per row, even, 2..320
     * @param height        rows, 1..300
     * @param busyTimeoutMs limit for every BUSY_N wait, {@code <= 0} for no limit
     * @throws IOException if the bus fails or BUSY_N never goes high
     */
    public Il91874Full(DisplayConn connection, int width, int height, long busyTimeoutMs)
            throws IOException {
        super(connection, width, height, busyTimeoutMs);
    }

    // ---- framebuffer -------------------------------------------------------------------

    /**
     * Colour of one framebuffer pixel.
     *
     * @param x column
     * @param y row
     * @return {@link #BLACK}, {@link #WHITE} or {@link #RED} (only in {@link #MODE_KWR}; {@code BLACK} when out of range)
     */
    public int getPixel(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) return BLACK;
        int index = y * rowBytes + (x >> 3);
        int mask = 0x80 >> (x & 7);
        if (red != null && mode == MODE_KWR && (red[index] & mask) != 0) return RED;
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

    // ---- updates -----------------------------------------------------------------------

    /**
     * Update only a window without {@code DFV_EN}; see
     * {@link #showRegion(int, int, int, int, boolean)}.
     *
     * @param x left column
     * @param y top row
     * @param w width in pixels
     * @param h height in pixels
     * @throws IllegalArgumentException if the window is empty or outside the panel
     * @throws IOException on a bus error or BUSY_N timeout
     */
    public void showRegion(int x, int y, int w, int h) throws IOException {
        showRegion(x, y, w, h, false);
    }

    /**
     * Update only a window: write just its bytes, then refresh it
     * ({@code PDRF}). PON, PDTM1 / PDTM2 with the window's bytes (x and w
     * widened to whole 8-pixel columns), PDRF with the window, wait BUSY_N,
     * POF. Saves SPI time; the waveform is the OTP waveform (the datasheet
     * defines no partial waveform), so flicker-freeness is unconfirmed.
     *
     * @param x              left column
     * @param y              top row
     * @param w              width in pixels
     * @param h              height in pixels
     * @param dataFollowVcom {@code DFV_EN} (B/W mode only): pixels whose NEW
     *                       and OLD bits are equal in the window follow the VCOM LUT
     * @throws IllegalArgumentException if the window is empty or outside the panel
     * @throws IOException on a bus error or BUSY_N timeout
     */
    public void showRegion(int x, int y, int w, int h, boolean dataFollowVcom) throws IOException {
        if (w <= 0 || h <= 0) throw new IllegalArgumentException("empty window");
        if (x < 0) { w += x; x = 0; }
        if (y < 0) { h += y; y = 0; }
        if (x >= width || y >= height || w <= 0 || h <= 0) {
            throw new IllegalArgumentException("window outside the panel");
        }
        int x0 = x & ~7;
        int x1 = Math.min((x + w - 1) | 7, rowBytes * 8 - 1);
        int y0 = y;
        int y1 = Math.min(y + h - 1, height - 1);
        int ww = x1 - x0 + 1;
        int len = y1 - y0 + 1;
        byte[] win = {
            (byte) ((x0 >> 8) & 1), (byte) (x0 & 0xF8),
            (byte) ((y0 >> 8) & 1), (byte) (y0 & 0xFF),
            (byte) ((ww >> 8) & 1), (byte) (ww & 0xF8),
            (byte) ((len >> 8) & 1), (byte) (len & 0xFF)};
        if (asleep) wake();
        powerOn();
        int winBytes = ww / 8;
        for (int plane = 0; plane < 2; plane++) {
            connection.sendCommand(plane == 0 ? CMD_PDTM1 : CMD_PDTM2, win);
            // KW: PDTM1 = OLD = NOT NEW, PDTM2 = NEW (both from the B/W buffer);
            // KWR: PDTM1 = B/W plane, PDTM2 = red plane.
            byte[] buf = plane == 0 || mode == MODE_KW ? bw : red;
            boolean invert = mode == MODE_KW && plane == 0;
            for (int row = y0; row <= y1; row++) {
                if (buf == null) {
                    sendZeros(winBytes);
                } else {
                    int start = row * rowBytes + (x0 >> 3);
                    if (invert) {
                        sendInverted(buf, start, start + winBytes);
                    } else {
                        connection.sendData(java.util.Arrays.copyOfRange(buf, start, start + winBytes));
                    }
                }
            }
        }
        if (dataFollowVcom && mode == MODE_KW) win[0] |= (byte) 0x80;
        connection.sendCommand(CMD_PDRF, win);
        waitReady();
        powerOff();
    }

    /**
     * Hardware reset and initialisation (exit from deep sleep). Framebuffers are kept.
     *
     * @throws IOException on a bus error or BUSY_N timeout
     */
    @Override
    public void wake() throws IOException {
        super.wake();
    }

    /**
     * Wait for BUSY_N to go high.
     *
     * @param timeoutMs limit in milliseconds, {@code <= 0} for no limit
     * @return {@code true} when ready, {@code false} on timeout
     * @throws IOException on a bus error
     */
    public boolean waitBusy(long timeoutMs) throws IOException {
        return connection.waitBusy(false, timeoutMs);
    }

    // ---- settings ----------------------------------------------------------------------

    private void writePsr() throws IOException {
        connection.sendCommand(CMD_PSR, new byte[] {(byte) psr});
    }

    private static int code(double value, double base, double step, int maxCode) {
        int c = (int) ((value - base) / step + 0.5);
        return Math.max(0, Math.min(maxCode, c));
    }

    /**
     * Pixel mode ({@code PSR.BWR} and the matching {@code CDI} value). The
     * framebuffer is kept.
     *
     * @param mode {@link #MODE_KW} (black/white, default) or {@link #MODE_KWR}
     *             (black/white/red; allocates the red plane, needs KWR
     *             waveforms in OTP)
     * @throws IOException on a bus error
     */
    public void setMode(int mode) throws IOException {
        if (mode == MODE_KWR) {
            if (red == null) red = new byte[size];
            this.mode = MODE_KWR;
            psr &= ~0x10;
            cdi = 0xD7;
        } else {
            this.mode = MODE_KW;
            psr |= 0x10;
            cdi = 0x97;
        }
        writePsr();
        connection.sendCommand(CMD_CDI, new byte[] {(byte) cdi});
    }

    /**
     * Mirror the picture: {@code horizontal} clears SHL, {@code vertical}
     * clears UD. The framebuffer is unchanged.
     *
     * @param horizontal mirror left/right
     * @param vertical   mirror top/bottom
     * @throws IOException on a bus error
     */
    public void setFlip(boolean horizontal, boolean vertical) throws IOException {
        if (horizontal) psr &= ~0x04; else psr |= 0x04;
        if (vertical) psr &= ~0x08; else psr |= 0x08;
        writePsr();
    }

    /**
     * Source/gate power ({@code PWR}, internal DC-DC).
     *
     * <p>Advanced: the values must match the panel vendor's; a wrong set can
     * drive the panel outside its rating. The driver does not write PWR by
     * default.
     *
     * @param vsh  positive source voltage, 2.4..11.0 V (0.2 V steps)
     * @param vsl  negative source voltage magnitude, 2.4..11.0 V
     * @param vshr red source voltage, signed, |value| 2.4..11.0 V
     * @param vgh  gate voltage magnitude: 16, 15, 14 or 13 V (VGL = -VGH)
     * @throws IOException on a bus error
     */
    public void setPower(double vsh, double vsl, double vshr, double vgh) throws IOException {
        int lv = Math.max(0, Math.min(3, (int) (16.0 - vgh + 0.5)));
        connection.sendCommand(CMD_PWR, new byte[] {
            0x03,                // VDS_EN | VDG_EN
            (byte) lv,           // VCOM_HV = 0, VGHL_LV[1:0]
            (byte) code(vsh, 2.4, 0.2, 0x2B),
            (byte) code(Math.abs(vsl), 2.4, 0.2, 0x2B),
            (byte) (code(Math.abs(vshr), 2.4, 0.2, 0x2B) | (vshr < 0 ? 0x40 : 0))});
    }

    /**
     * VCOM_DC ({@code VDCS}): -0.10 .. -3.00 V in 0.05 V steps.
     *
     * @param volts VCOM voltage, e.g. the value printed on the panel label
     * @throws IOException on a bus error
     */
    public void setVcomDc(double volts) throws IOException {
        connection.sendCommand(CMD_VDCS, new byte[] {(byte) code(-0.10 - volts, 0.0, 0.05, 0x3A)});
    }

    /**
     * Oscillator / frame rate ({@code OSC}, 0x30): raw fields. The datasheet
     * maps them to 20..197 Hz (power-on 0x3C = 76.29 Hz); the driver does not
     * convert a frequency.
     *
     * @param selDiv SEL_DIV, 0..3
     * @param selF   SEL_F, 0..63
     * @throws IOException on a bus error
     */
    public void setOsc(int selDiv, int selF) throws IOException {
        connection.sendCommand(CMD_OSC, new byte[] {(byte) (((selDiv & 3) << 6) | (selF & 0x3F))});
    }

    /**
     * Booster soft start ({@code BTST}).
     *
     * @param a phase A byte
     * @param b phase B byte
     * @param c phase C byte
     * @throws IOException on a bus error
     */
    public void setSoftStart(int a, int b, int c) throws IOException {
        connection.sendCommand(CMD_BTST, new byte[] {(byte) a, (byte) b, (byte) c});
    }

    /**
     * Power-off sequence ({@code PFS}): VSH, VSL and VSHR off delays.
     *
     * @param vshMs  5, 10, 20 or 40 (the nearest value is used)
     * @param vslMs  5, 10, 20 or 40
     * @param vshrMs 5, 10, 20 or 40
     * @throws IOException on a bus error
     */
    public void setPowerOffDelays(int vshMs, int vslMs, int vshrMs) throws IOException {
        connection.sendCommand(CMD_PFS, new byte[] {
            (byte) ((delayCode(vshMs) << 4) | (delayCode(vslMs) << 2) | delayCode(vshrMs))});
    }

    private static int delayCode(int ms) {
        return ms < 8 ? 0 : ms < 15 ? 1 : ms < 30 ? 2 : 3;
    }

    /**
     * VCOM and data interval ({@code CDI}, one parameter byte).
     *
     * @param cdi      interval code, 0..15 (0b0111 = 10 hsync)
     * @param border   border VBD, 0..3 (2 in KW mode as at initialisation, 3 in KWR)
     * @param polarity data polarity DDX, 0..3; the framebuffer mapping assumes
     *                 1, changing it is the caller's responsibility
     * @throws IOException on a bus error
     */
    public void setInterval(int cdi, int border, int polarity) throws IOException {
        this.cdi = ((border & 3) << 6) | ((polarity & 3) << 4) | (cdi & 0x0F);
        connection.sendCommand(CMD_CDI, new byte[] {(byte) this.cdi});
    }

    /**
     * Temperature sensor source ({@code TSE}): internal (default) or external
     * LM75. {@code TSE} is only active after {@code PON}, so the value is
     * stored and sent right after {@code PON} inside {@link #show()} and
     * {@link #showRegion(int, int, int, int)}.
     *
     * @param external {@code true} selects the external sensor
     * @param offset   temperature offset, -7..+7 degrees Celsius (sign + magnitude)
     */
    public void setTemperatureSensor(boolean external, int offset) {
        int o = Math.max(-7, Math.min(7, offset));
        tse = (external ? 0x80 : 0x00) | (o < 0 ? 0x08 : 0x00) | Math.abs(o);
    }

    /**
     * Load one user waveform table and select register LUTs
     * ({@code PSR.REG = 1}). {@code LUTC} is 44 bytes, the other tables 42
     * (each checked); untested: the datasheet gives no example waveform.
     *
     * @param table 0 = VCOM, 1 = W-W, 2 = B-W (R), 3 = W-B (W), 4 = B-B (B)
     * @param data  table bytes
     * @throws IllegalArgumentException if {@code table} is not 0..4 or {@code data} has the wrong length
     * @throws IOException on a bus error
     */
    public void writeLut(int table, byte[] data) throws IOException {
        if (table < 0 || table > 4) throw new IllegalArgumentException("table must be 0..4");
        if (data.length != (table == 0 ? 44 : 42)) {
            throw new IllegalArgumentException("table " + table + " needs " + (table == 0 ? 44 : 42) + " bytes");
        }
        connection.sendCommand(CMD_LUTC + table, data);
        psr |= 0x20;
        writePsr();
    }

    /**
     * Send a raw command and parameters (escape hatch).
     *
     * @param command command byte
     * @param data    parameter bytes
     * @throws IOException on a bus error
     */
    public void sendCommand(int command, byte[] data) throws IOException {
        connection.sendCommand(command, data);
    }

    // ---- reads (half-duplex wiring only) -----------------------------------------------

    private byte[] read(int cmd, int length) throws IOException {
        connection.sendCommand(cmd, new byte[0]);
        return connection.readData(length);
    }

    /**
     * Read {@code FLG}: bit 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag, 2 PON, 1 POF,
     * 0 BUSY_N.
     *
     * @return the status byte (0..255)
     * @throws IOException on a bus error
     */
    public int readStatus() throws IOException {
        return read(CMD_FLG, 1)[0] & 0xFF;
    }

    /**
     * Read the internal temperature sensor ({@code TSC}). The booster must be
     * on, so the driver powers on around the read when it is off.
     *
     * @return signed degrees Celsius
     * @throws IOException on a bus error
     */
    public int readTemperature() throws IOException {
        boolean wasOn = powered;
        if (!wasOn) {
            connection.sendCommand(CMD_PON, new byte[0]);
            powered = true;
            waitReady();
        }
        int value = read(CMD_TSC, 2)[0]; // signed byte
        if (!wasOn) powerOff();
        return value;
    }

    /**
     * Read {@code REV}.
     *
     * @return LUT_REV (one byte, 0..255)
     * @throws IOException on a bus error
     */
    public int readRevision() throws IOException {
        return read(CMD_REV, 1)[0] & 0xFF;
    }

    /**
     * Read the measured VCOM ({@code VV}).
     *
     * @return volts, -0.10 V - 0.05 V x VV[5:0]
     * @throws IOException on a bus error
     */
    public double readVcom() throws IOException {
        return -0.10 - 0.05 * (read(CMD_VV, 1)[0] & 0x3F);
    }

    /**
     * Read low-power detection ({@code LPD}).
     *
     * @return {@code true} when the supply is low
     * @throws IOException on a bus error
     */
    public boolean readLowPower() throws IOException {
        return (read(CMD_LPD, 1)[0] & 1) == 0;
    }

    /**
     * Read OTP bytes from address 0 ({@code ROTP}; the dummy byte is dropped).
     *
     * @param length number of bytes
     * @return the OTP contents
     * @throws IOException on a bus error
     */
    public byte[] readOtp(int length) throws IOException {
        connection.sendCommand(CMD_ROTP, new byte[0]);
        connection.readData(1);
        return connection.readData(length);
    }
}
