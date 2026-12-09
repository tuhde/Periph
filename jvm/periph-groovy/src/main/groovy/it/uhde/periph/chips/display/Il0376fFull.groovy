package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.DisplayConn

/**
 * IL0376F black/white/red e-paper controller — full driver.
 *
 * <p>Extends {@link Il0376fMinimal} with drawing helpers, pixel mode / scan
 * direction, power, VCOM, frame rate, soft start, CDI, temperature-sensor
 * source, waveform replacement and the read commands (status, temperature,
 * revision, VCOM, low power). The chip has no partial window, deep sleep,
 * auto sequence or OTP.
 *
 * <p>Register layouts follow the IL0376F datasheet; see
 * {@code specs/display/il0376f.md}. The {@code read*} methods need a half-duplex wire mode; with a SIMPLEX
 * connection they throw {@link UnsupportedOperationException}.
 */
@CompileStatic
class Il0376fFull extends Il0376fMinimal {

    /** PLL frame rate in Hz, [M - 1][N - 1] (power-on M = 5, N = 2 = 50 Hz). */
    private static final int[][] PLL_RATES = [
        [20, 10, 7, 5, 4, 3, 3] as int[],
        [39, 20, 13, 10, 8, 7, 6] as int[],
        [59, 29, 20, 15, 12, 10, 8] as int[],
        [78, 39, 26, 20, 16, 13, 11] as int[],
        [98, 50, 33, 24, 20, 16, 14] as int[],
        [117, 59, 39, 29, 23, 20, 17] as int[],
        [137, 68, 46, 34, 27, 23, 20] as int[]] as int[][]

    /**
     * Construct a 200 x 300 driver with a 30 s BUSY_N timeout.
     *
     * @param connection display connection
     * @param waveform   the eight 15-byte LUTs (120 bytes)
     */
    Il0376fFull(DisplayConn connection, byte[] waveform) {
        super(connection, waveform)
    }

    /**
     * Construct the driver; see {@link Il0376fMinimal}.
     *
     * @param connection    display connection
     * @param waveform      the eight 15-byte LUTs (120 bytes)
     * @param width         pixels per row, even, 2..200
     * @param height        rows, 1..300
     * @param busyTimeoutMs limit for every BUSY_N wait, {@code <= 0} for no limit
     */
    Il0376fFull(DisplayConn connection, byte[] waveform, int width, int height, long busyTimeoutMs) {
        super(connection, waveform, width, height, busyTimeoutMs)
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
     * @return {@link #BLACK}, {@link #GRAY1}, {@link #GRAY2}, {@link #WHITE} or {@link #RED} ({@code BLACK} when out of range)
     */
    int getPixel(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) return BLACK
        if (red != null && (red[y * redRowBytes + (x >> 3)] & (0x80 >> (x & 7))) != 0) return RED
        (bw[y * bwRowBytes + (x >> 2)] >> (6 - 2 * (x & 3))) & 3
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

    /** Hardware reset and initialisation (LUTs rewritten). Framebuffers are kept. */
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
     * Pixel mode ({@code PSR.KWR}): {@link #MODE_KW} (default, {@code KWR = 1},
     * LUT1 only) or {@link #MODE_KWR} ({@code KWR = 0}, LUT1 + LUT2; makes
     * {@link #RED} available and allocates the red plane). The framebuffer is
     * kept.
     */
    void setMode(int mode) {
        if (mode == MODE_KWR) {
            if (red == null) red = new byte[redSize]
            pixelMode = MODE_KWR
            psr &= ~0x10
        } else {
            pixelMode = MODE_KW
            psr |= 0x10
        }
        writePsr()
    }

    /**
     * Replace the eight LUTs (0x20..0x27) and write them now.
     *
     * @param waveform 120 bytes
     * @throws IllegalArgumentException if the waveform is not 120 bytes
     */
    void setWaveform(byte[] waveform) {
        checkWaveform(waveform)
        lutData = Arrays.copyOf(waveform, waveform.length)
        writeLuts()
    }

    /** Mirror the picture: {@code horizontal} clears SHL, {@code vertical} clears UD. */
    void setFlip(boolean horizontal, boolean vertical) {
        if (horizontal) psr &= ~0x04 else psr |= 0x04
        if (vertical) psr &= ~0x08 else psr |= 0x08
        writePsr()
    }

    /**
     * Power setting ({@code PWR}, internal DC-DC); kept across {@link #wake()}.
     *
     * <p>Advanced: the values must match the panel vendor's; a wrong set can
     * drive the panel outside its rating.
     *
     * @param rvshls source supply selection 0..3 (0 = +2.4..8 V / -2.4..-8 V,
     *               1 = +2.4..8 V / -15 V, 2 = +15 V / -2.4..-8 V, 3 = +15 V / -15 V)
     * @param vgh    gate high level, 17..20 V (VGL = -(VGH - 0.7))
     * @param vdps   red-LUT positive source level, 2.4..8.0 V (0.2 V steps)
     * @param vdns   red-LUT negative source level, -2.4..-8.0 V
     */
    void setPower(int rvshls, double vgh, double vdps, double vdns) {
        pwr = [
            (byte) (((rvshls & 3) << 2) | 0x03),
            (byte) Math.max(0, Math.min(3, (int) (20.0d - vgh + 0.5d))),
            (byte) code(vdps, 2.4d, 0.2d, 0x1C),
            (byte) code(-vdns, 2.4d, 0.2d, 0x1C)] as byte[]
        connection.sendCommand(CMD_PWR, Arrays.copyOf(pwr, pwr.length))
    }

    /** VCOM_DC ({@code VDCS}): 0 .. -6.3 V in 0.1 V steps. */
    void setVcomDc(double volts) {
        connection.sendCommand(CMD_VDCS, [(byte) code(-volts, 0.0d, 0.1d, 0x3F)] as byte[])
    }

    /** Frame rate ({@code PLL}): the nearest rate of the datasheet's M/N table, 3..137 Hz. */
    void setFrameRate(int hz) {
        int bm = 5
        int bn = 2
        int best = Integer.MAX_VALUE
        for (int m = 1; m <= 7; m++) {
            for (int n = 1; n <= 7; n++) {
                int d = Math.abs(PLL_RATES[m - 1][n - 1] - hz)
                if (d < best) { best = d; bm = m; bn = n }
            }
        }
        connection.sendCommand(CMD_PLL, [(byte) ((bm << 3) | bn)] as byte[])
    }

    /** Booster soft start ({@code BTST}): phase A, B, C bytes. */
    void setSoftStart(int a, int b, int c) {
        connection.sendCommand(CMD_BTST, [(byte) a, (byte) b, (byte) c] as byte[])
    }

    /**
     * VCOM and data interval ({@code CDI}); kept across {@link #wake()}.
     *
     * @param cdi            interval code, 0..15 (7 = 10 hsync, the power-on value)
     * @param borderFloating {@code true} floats the border (SD_BDHZ)
     * @param ddx            data polarity: 1 (default, 00 = black, 11 = white) or 0
     *                       (reversed; the driver then inverts its black/white stream)
     */
    void setInterval(int cdi, boolean borderFloating = false, int ddx = 1) {
        this.ddx = ddx != 0 ? 1 : 0
        this.cdi = (borderFloating ? 0x20 : 0x00) | (this.ddx << 4) | (cdi & 0x0F)
        connection.sendCommand(CMD_CDI, [(byte) this.cdi] as byte[])
    }

    /**
     * Temperature sensor source ({@code TSE}); kept across {@link #wake()}.
     *
     * @param external {@code true} selects the external LM75 ({@code 0x80}, the
     *                 initialisation default), {@code false} the internal sensor
     */
    void setTemperatureSensor(boolean external) {
        tse = external ? 0x80 : 0x00
        connection.sendCommand(CMD_TSE, [(byte) tse] as byte[])
    }

    /** Send a raw command and parameters (escape hatch). */
    void sendCommand(int command, byte[] data) {
        connection.sendCommand(command, data)
    }

    // ---- reads (half-duplex wiring only) -----------------------------------------------

    private byte[] read(int cmd, int length) {
        connection.sendCommand(cmd, new byte[0])
        connection.readData(length)
    }

    /** Read {@code FLG}: bit 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag, 2 PON, 1 POF, 0 BUSY_N. */
    int readStatus() {
        read(CMD_FLG, 1)[0] & 0xFF
    }

    /**
     * Read the temperature sensor ({@code TSC}); the driver powers on around
     * the read when the DC-DC is off. With the external sensor selected (the
     * initialisation default) the value is the LM75 reading D[10:0] / 8 in
     * whole degrees Celsius; with the internal sensor it is the raw TS[3:0]
     * code (the datasheet layout is unclear).
     */
    int readTemperature() {
        boolean wasOn = powered
        if (!wasOn) powerOn()
        byte[] b = read(CMD_TSC, 2)
        if (!wasOn) powerOff()
        if ((tse & 0x80) != 0) {
            int v = (((b[0] & 0xFF) << 8) | (b[1] & 0xFF)) >> 5
            if (v > 1023) v -= 2048
            return Math.floorDiv(v, 8)
        }
        b[0] & 0x0F
    }

    /** Read {@code REV} (one byte). */
    int readRevision() {
        read(CMD_REV, 1)[0] & 0xFF
    }

    /** Read the measured VCOM ({@code VV}): -0.1 V x VV[5:0]. */
    double readVcom() {
        -0.1d * (read(CMD_VV, 1)[0] & 0x3F)
    }

    /** Read low-power detection ({@code LPD}): {@code true} when the supply is low (VDD &lt; 2.5 V). */
    boolean readLowPower() {
        (read(CMD_LPD, 1)[0] & 1) == 0
    }
}
