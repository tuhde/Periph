package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.DisplayConn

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
@CompileStatic
class Il91874Full extends Il91874Minimal {

    /**
     * Construct a 320 x 300 driver with a 30 s BUSY_N timeout.
     *
     * @param connection display connection
     */
    Il91874Full(DisplayConn connection) {
        super(connection)
    }

    /**
     * Construct the driver; see {@link Il91874Minimal}.
     *
     * @param connection    display connection
     * @param width         pixels per row, even, 2..320
     * @param height        rows, 1..300
     * @param busyTimeoutMs limit for every BUSY_N wait, {@code <= 0} for no limit
     */
    Il91874Full(DisplayConn connection, int width, int height, long busyTimeoutMs) {
        super(connection, width, height, busyTimeoutMs)
    }

    private static int code(double value, double base, double step, int maxCode) {
        int c = (int) ((value - base) / step + 0.5d)
        Math.max(0, Math.min(maxCode, c))
    }

    // ---- framebuffer -------------------------------------------------------------------

    /**
     * Colour of one framebuffer pixel.
     *
     * @param x column
     * @param y row
     * @return {@link #BLACK}, {@link #WHITE} or {@link #RED} (only in {@link #MODE_KWR}; {@code BLACK} when out of range)
     */
    int getPixel(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) return BLACK
        int index = y * rowBytes + (x >> 3)
        int mask = 0x80 >> (x & 7)
        if (red != null && pixelMode == MODE_KWR && (red[index] & mask) != 0) return RED
        (bw[index] & mask) != 0 ? WHITE : BLACK
    }

    /** Bresenham line into the framebuffer. */
    void drawLine(int x0, int y0, int x1, int y1, int color = BLACK) {
        int cx = x0
        int cy = y0
        int dx = Math.abs(x1 - x0)
        int dy = -Math.abs(y1 - y0)
        int sx = x0 < x1 ? 1 : -1
        int sy = y0 < y1 ? 1 : -1
        int err = dx + dy
        while (true) {
            setPixel(cx, cy, color)
            if (cx == x1 && cy == y1) break
            int e2 = 2 * err
            if (e2 >= dy) { err += dy; cx += sx }
            if (e2 <= dx) { err += dx; cy += sy }
        }
    }

    /** Rectangle outline or, with {@code fill}, a filled rectangle into the framebuffer. */
    void drawRect(int x, int y, int w, int h, int color = BLACK, boolean fill = false) {
        if (w <= 0 || h <= 0) return
        if (fill) {
            for (int j = 0; j < h; j++) {
                for (int i = 0; i < w; i++) setPixel(x + i, y + j, color)
            }
            return
        }
        drawLine(x, y, x + w - 1, y, color)
        drawLine(x, y + h - 1, x + w - 1, y + h - 1, color)
        drawLine(x, y, x, y + h - 1, color)
        drawLine(x + w - 1, y, x + w - 1, y + h - 1, color)
    }

    /**
     * Copy a 1-bit-per-pixel bitmap (row-major, MSB-first, rows padded to
     * whole bytes) into the framebuffer. Set bits are drawn in {@code color},
     * clear bits leave the framebuffer unchanged.
     */
    void blit(int x, int y, byte[] data, int w, int h, int color = BLACK) {
        if (w <= 0 || h <= 0) return
        int rb = (w + 7).intdiv(8)
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                if ((data[j * rb + (i >> 3)] & (0x80 >> (i & 7))) != 0) setPixel(x + i, y + j, color)
            }
        }
    }

    // ---- updates -----------------------------------------------------------------------

    /**
     * Update only a window: write just its bytes, then refresh it
     * ({@code PDRF}). PON, PDTM1 / PDTM2 with the window's bytes (x and w
     * widened to whole 8-pixel columns), PDRF with the window, wait BUSY_N,
     * POF. Saves SPI time; the waveform is the OTP waveform (the datasheet
     * defines no partial waveform), so flicker-freeness is unconfirmed.
     *
     * @param dataFollowVcom {@code DFV_EN} (B/W mode only): pixels whose NEW
     *                       and OLD bits are equal in the window follow the VCOM LUT
     * @throws IllegalArgumentException if the window is empty or outside the panel
     * @throws IOException on a bus error or BUSY_N timeout
     */
    void showRegion(int x, int y, int w, int h, boolean dataFollowVcom = false) {
        int wx = x
        int wy = y
        int ww = w
        int wh = h
        if (ww <= 0 || wh <= 0) throw new IllegalArgumentException('empty window')
        if (wx < 0) { ww += wx; wx = 0 }
        if (wy < 0) { wh += wy; wy = 0 }
        if (wx >= width || wy >= height || ww <= 0 || wh <= 0) {
            throw new IllegalArgumentException('window outside the panel')
        }
        int x0 = wx & ~7
        int x1 = Math.min((wx + ww - 1) | 7, rowBytes * 8 - 1)
        int y0 = wy
        int y1 = Math.min(wy + wh - 1, height - 1)
        int winW = x1 - x0 + 1
        int len = y1 - y0 + 1
        byte[] win = [
            (byte) ((x0 >> 8) & 1), (byte) (x0 & 0xF8),
            (byte) ((y0 >> 8) & 1), (byte) (y0 & 0xFF),
            (byte) ((winW >> 8) & 1), (byte) (winW & 0xF8),
            (byte) ((len >> 8) & 1), (byte) (len & 0xFF)] as byte[]
        if (asleep) wake()
        powerOn()
        int winBytes = winW.intdiv(8)
        for (int plane = 0; plane < 2; plane++) {
            connection.sendCommand(plane == 0 ? CMD_PDTM1 : CMD_PDTM2, win)
            // KW: PDTM1 = OLD = NOT NEW, PDTM2 = NEW (both from the B/W buffer);
            // KWR: PDTM1 = B/W plane, PDTM2 = red plane.
            byte[] buf = plane == 0 || pixelMode == MODE_KW ? bw : red
            boolean invert = pixelMode == MODE_KW && plane == 0
            for (int row = y0; row <= y1; row++) {
                if (buf == null) {
                    sendZeros(winBytes)
                } else {
                    int start = row * rowBytes + (x0 >> 3)
                    if (invert) {
                        sendInverted(buf, start, start + winBytes)
                    } else {
                        connection.sendData(Arrays.copyOfRange(buf, start, start + winBytes))
                    }
                }
            }
        }
        if (dataFollowVcom && pixelMode == MODE_KW) win[0] = (byte) (win[0] | 0x80)
        connection.sendCommand(CMD_PDRF, win)
        waitReady()
        powerOff()
    }

    /** Hardware reset and initialisation (exit from deep sleep). Framebuffers are kept. */
    @Override
    void wake() {
        super.wake()
    }

    /**
     * Wait for BUSY_N to go high.
     *
     * @param timeoutMs limit in milliseconds, {@code <= 0} for no limit
     * @return {@code true} when ready, {@code false} on timeout
     */
    boolean waitBusy(long timeoutMs) {
        connection.waitBusy(false, timeoutMs)
    }

    // ---- settings ----------------------------------------------------------------------

    private void writePsr() {
        connection.sendCommand(CMD_PSR, [(byte) psr] as byte[])
    }

    /**
     * Pixel mode ({@code PSR.BWR} and the matching {@code CDI} value):
     * {@link #MODE_KW} (black/white, default) or {@link #MODE_KWR}
     * (black/white/red; allocates the red plane, needs KWR waveforms in OTP).
     * The framebuffer is kept.
     */
    void setMode(int mode) {
        if (mode == MODE_KWR) {
            if (red == null) red = new byte[size]
            pixelMode = MODE_KWR
            psr = psr & ~0x10
            cdi = 0xD7
        } else {
            pixelMode = MODE_KW
            psr = psr | 0x10
            cdi = 0x97
        }
        writePsr()
        connection.sendCommand(CMD_CDI, [(byte) cdi] as byte[])
    }

    /** Mirror the picture: {@code horizontal} clears SHL, {@code vertical} clears UD. */
    void setFlip(boolean horizontal, boolean vertical) {
        psr = horizontal ? (psr & ~0x04) : (psr | 0x04)
        psr = vertical ? (psr & ~0x08) : (psr | 0x08)
        writePsr()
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
     */
    void setPower(double vsh, double vsl, double vshr, double vgh = 16.0d) {
        int lv = Math.max(0, Math.min(3, (int) (16.0d - vgh + 0.5d)))
        connection.sendCommand(CMD_PWR, [
            (byte) 0x03,          // VDS_EN | VDG_EN
            (byte) lv,            // VCOM_HV = 0, VGHL_LV[1:0]
            (byte) code(vsh, 2.4d, 0.2d, 0x2B),
            (byte) code(Math.abs(vsl), 2.4d, 0.2d, 0x2B),
            (byte) (code(Math.abs(vshr), 2.4d, 0.2d, 0x2B) | (vshr < 0 ? 0x40 : 0))] as byte[])
    }

    /** VCOM_DC ({@code VDCS}): -0.10 .. -3.00 V in 0.05 V steps. */
    void setVcomDc(double volts) {
        connection.sendCommand(CMD_VDCS, [(byte) code(-0.10d - volts, 0.0d, 0.05d, 0x3A)] as byte[])
    }

    /**
     * Oscillator / frame rate ({@code OSC}, 0x30): raw fields. The datasheet
     * maps them to 20..197 Hz (power-on 0x3C = 76.29 Hz); the driver does not
     * convert a frequency.
     *
     * @param selDiv SEL_DIV, 0..3
     * @param selF   SEL_F, 0..63
     */
    void setOsc(int selDiv, int selF) {
        connection.sendCommand(CMD_OSC, [(byte) (((selDiv & 3) << 6) | (selF & 0x3F))] as byte[])
    }

    /** Booster soft start ({@code BTST}): phase A, B, C bytes. */
    void setSoftStart(int a, int b, int c) {
        connection.sendCommand(CMD_BTST, [(byte) a, (byte) b, (byte) c] as byte[])
    }

    /**
     * Power-off sequence ({@code PFS}): VSH, VSL and VSHR off delays in ms (5,
     * 10, 20 or 40; the nearest value is used).
     */
    void setPowerOffDelays(int vshMs, int vslMs, int vshrMs) {
        connection.sendCommand(CMD_PFS, [(byte) ((delayCode(vshMs) << 4) | (delayCode(vslMs) << 2) | delayCode(vshrMs))] as byte[])
    }

    private static int delayCode(int ms) {
        ms < 8 ? 0 : ms < 15 ? 1 : ms < 30 ? 2 : 3
    }

    /**
     * VCOM and data interval ({@code CDI}, one parameter byte).
     *
     * @param cdi      interval code, 0..15 (0b0111 = 10 hsync)
     * @param border   border VBD, 0..3 (2 in KW mode as at initialisation, 3 in KWR)
     * @param polarity data polarity DDX, 0..3; the framebuffer mapping assumes 1
     */
    void setInterval(int cdi, int border = 2, int polarity = 1) {
        this.cdi = ((border & 3) << 6) | ((polarity & 3) << 4) | (cdi & 0x0F)
        connection.sendCommand(CMD_CDI, [(byte) this.cdi] as byte[])
    }

    /**
     * Temperature sensor source ({@code TSE}): internal (default) or external
     * LM75, offset -7..+7 degrees Celsius (sign + magnitude). {@code TSE} is
     * only active after {@code PON}, so the value is stored and sent right
     * after {@code PON} inside {@link #show()} and {@link #showRegion}.
     */
    void setTemperatureSensor(boolean external, int offset = 0) {
        int o = Math.max(-7, Math.min(7, offset))
        tse = (external ? 0x80 : 0x00) | (o < 0 ? 0x08 : 0x00) | Math.abs(o)
    }

    /**
     * Load one user waveform table and select register LUTs
     * ({@code PSR.REG = 1}). {@code LUTC} is 44 bytes, the other tables 42
     * (each checked); untested: the datasheet gives no example waveform.
     *
     * @param table 0 = VCOM, 1 = W-W, 2 = B-W (R), 3 = W-B (W), 4 = B-B (B)
     * @param data  table bytes
     * @throws IllegalArgumentException if {@code table} is not 0..4 or {@code data} has the wrong length
     */
    void writeLut(int table, byte[] data) {
        if (table < 0 || table > 4) throw new IllegalArgumentException('table must be 0..4')
        if (data.length != (table == 0 ? 44 : 42)) {
            throw new IllegalArgumentException("table ${table} needs ${table == 0 ? 44 : 42} bytes".toString())
        }
        connection.sendCommand(CMD_LUTC + table, data)
        psr = psr | 0x20
        writePsr()
    }

    /** Send a raw command and parameters (escape hatch). */
    void sendCommand(int command, byte[] data = new byte[0]) {
        connection.sendCommand(command, data)
    }

    // ---- reads (half-duplex wiring only) -----------------------------------------------

    private byte[] read(int cmd, int length) {
        connection.sendCommand(cmd, new byte[0])
        connection.readData(length)
    }

    /** Read {@code FLG}: 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag, 2 PON, 1 POF, 0 BUSY_N. */
    int readStatus() {
        read(CMD_FLG, 1)[0] & 0xFF
    }

    /**
     * Read the internal temperature sensor ({@code TSC}) in signed degrees
     * Celsius. The booster must be on, so the driver powers on around the read
     * when it is off.
     */
    int readTemperature() {
        boolean wasOn = powered
        if (!wasOn) {
            connection.sendCommand(CMD_PON, new byte[0])
            powered = true
            waitReady()
        }
        int value = (int) read(CMD_TSC, 2)[0]
        if (!wasOn) powerOff()
        return value
    }

    /**
     * Read {@code REV}.
     *
     * @return LUT_REV (one byte, 0..255)
     */
    int readRevision() {
        read(CMD_REV, 1)[0] & 0xFF
    }

    /** Read the measured VCOM ({@code VV}) in volts: -0.10 V - 0.05 V x VV[5:0]. */
    double readVcom() {
        -0.10d - 0.05d * (read(CMD_VV, 1)[0] & 0x3F)
    }

    /** Read low-power detection ({@code LPD}): {@code true} when the supply is low. */
    boolean readLowPower() {
        (read(CMD_LPD, 1)[0] & 1) == 0
    }

    /** Read OTP bytes from address 0 ({@code ROTP}; the dummy byte is dropped). */
    byte[] readOtp(int length) {
        connection.sendCommand(CMD_ROTP, new byte[0])
        connection.readData(1)
        connection.readData(length)
    }
}
