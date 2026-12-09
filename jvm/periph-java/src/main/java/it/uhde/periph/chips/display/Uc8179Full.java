package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;

/**
 * UC8179 black/white/red e-paper controller — full driver.
 *
 * <p>Extends {@link Uc8179Minimal} with drawing helpers, partial-window
 * updates, the auto sequence, pixel mode / scan direction, power and VCOM
 * settings, frame rate, user LUTs and the read commands (status, temperature,
 * revision, VCOM, low power, OTP).
 *
 * <p>Register layouts follow the UC8179c datasheet; see
 * {@code specs/display/uc8179.md}. The {@code read*} methods need a half-duplex wire mode; with a SIMPLEX
 * connection they throw {@link UnsupportedOperationException}.
 */
public class Uc8179Full extends Uc8179Minimal {

    /** Frame rate in Hz for PLL FRS codes 0..15 (UC8179 datasheet). */
    private static final int[] FRS_HZ = {5, 10, 15, 20, 30, 40, 50, 60, 70, 80, 90, 100, 110, 130, 150, 200};

    /**
     * Construct an 800 x 600 driver with a 60 s BUSY_N timeout.
     *
     * @param connection display connection
     * @throws IOException if the bus fails or BUSY_N never goes high
     */
    public Uc8179Full(DisplayConn connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver; see {@link Uc8179Minimal#Uc8179Minimal(DisplayConn, int, int, long)}.
     *
     * @param connection    display connection
     * @param width         pixels per row, a multiple of 8, 8..800
     * @param height        rows, 1..600
     * @param busyTimeoutMs limit for every BUSY_N wait, {@code <= 0} for no limit
     * @throws IOException if the bus fails or BUSY_N never goes high
     */
    public Uc8179Full(DisplayConn connection, int width, int height, long busyTimeoutMs)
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

    // ---- updates -----------------------------------------------------------------------

    /**
     * Update only a window: PTIN, PTL (window widened to whole 8-pixel
     * columns), the window's bytes of both planes, PON, DRF, POF, PTOUT. Saves
     * SPI time; the waveform is the OTP full waveform, so the panel still
     * flashes.
     *
     * @param x left column
     * @param y top row
     * @param w width in pixels
     * @param h height in pixels
     * @throws IllegalArgumentException if the window is empty or outside the panel
     * @throws IOException on a bus error or BUSY_N timeout
     */
    public void showRegion(int x, int y, int w, int h) throws IOException {
        if (w <= 0 || h <= 0) throw new IllegalArgumentException("empty window");
        if (x < 0) { w += x; x = 0; }
        if (y < 0) { h += y; y = 0; }
        if (x >= width || y >= height || w <= 0 || h <= 0) {
            throw new IllegalArgumentException("window outside the panel");
        }
        int x0 = x & ~7;
        int x1 = Math.min((x + w - 1) | 7, width - 1);
        int y0 = y;
        int y1 = Math.min(y + h - 1, height - 1);
        if (asleep) wake();
        connection.sendCommand(CMD_PTIN, new byte[0]);
        connection.sendCommand(CMD_PTL, new byte[] {
            (byte) ((x0 >> 8) & 3), (byte) (x0 & 0xF8),
            (byte) ((x1 >> 8) & 3), (byte) ((x1 & 0xF8) | 0x07),
            (byte) ((y0 >> 8) & 3), (byte) (y0 & 0xFF),
            (byte) ((y1 >> 8) & 3), (byte) (y1 & 0xFF),
            0x00}); // PT_SCAN = 0: scan only inside the window
        int winBytes = (x1 - x0 + 1) / 8;
        for (int plane = 0; plane < 2; plane++) {
            connection.sendCommand(plane == 0 ? CMD_DTM1 : CMD_DTM2, new byte[0]);
            byte[] buf = plane == 0 ? bw : red;
            for (int row = y0; row <= y1; row++) {
                if (buf == null) {
                    sendZeros(winBytes);
                } else {
                    int start = row * rowBytes + (x0 >> 3);
                    connection.sendData(java.util.Arrays.copyOfRange(buf, start, start + winBytes));
                }
            }
        }
        try {
            powerCycleRefresh();
        } finally {
            connection.sendCommand(CMD_PTOUT, new byte[0]);
        }
    }

    /**
     * Full-frame update using the {@code AUTO} sequence instead of PON/DRF/POF.
     *
     * <p>Unverified on this chip: on the sibling UC8276C, {@code AUTO} starts
     * no refresh (the call returns after the plane transfer and the panel keeps
     * its picture). Use {@link #show()} unless your panel is known to accept it.
     *
     * @param deepSleep {@code true} runs {@code AUTO 0xA7} (also enters deep sleep)
     * @throws IOException on a bus error or BUSY_N timeout
     */
    public void refreshAuto(boolean deepSleep) throws IOException {
        if (asleep) wake();
        writePlanes();
        connection.sendCommand(CMD_AUTO, new byte[] {(byte) (deepSleep ? 0xA7 : 0xA5)});
        waitReady();
        if (deepSleep) asleep = true;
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
     * Pixel mode.
     *
     * @param mode {@link #MODE_KWR} (black/white/red, default) or {@link #MODE_KW}
     *             (black/white with NEW/OLD; needs KW LUTs in OTP)
     * @throws IOException on a bus error
     */
    public void setMode(int mode) throws IOException {
        if (mode == MODE_KW) psr |= 0x10; else psr &= ~0x10;
        writePsr();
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
     * @param vdh  positive source voltage, 2.4..15.0 V (0.2 V steps)
     * @param vdl  negative source voltage magnitude, 2.4..15.0 V
     * @param vdhr red source voltage, 2.4..15.0 V
     * @param vgh  gate voltage magnitude: 9..12 or 17..20 V (VGL = -VGH)
     * @throws IOException on a bus error
     */
    public void setPower(double vdh, double vdl, double vdhr, double vgh) throws IOException {
        int lv = vgh < 14.0
            ? Math.max(0, Math.min(3, (int) (vgh - 9.0 + 0.5)))
            : 4 + Math.max(0, Math.min(3, (int) (vgh - 17.0 + 0.5)));
        connection.sendCommand(CMD_PWR, new byte[] {
            0x07,                // VSR_EN | VS_EN | VG_EN
            (byte) (0x10 | lv),  // VCOM_SLEW (fixed 1), VG_LVL[2:0]
            (byte) code(vdh, 2.4, 0.2, 0x3F),
            (byte) code(Math.abs(vdl), 2.4, 0.2, 0x3F),
            (byte) code(vdhr, 2.4, 0.2, 0x3F)});
    }

    /**
     * VCOM_DC ({@code VDCS}): -0.10 .. -3.30 V in 0.05 V steps.
     *
     * @param volts VCOM voltage, e.g. the value printed on the panel label
     * @throws IOException on a bus error
     */
    public void setVcomDc(double volts) throws IOException {
        connection.sendCommand(CMD_VDCS, new byte[] {(byte) code(-0.10 - volts, 0.0, 0.05, 0x40)});
    }

    /**
     * Frame rate ({@code PLL} FRS): the nearest rate of the 16-entry table.
     *
     * @param hz requested rate, 5..200 Hz
     * @throws IOException on a bus error
     */
    public void setFrameRate(int hz) throws IOException {
        int best = 0;
        int bestDiff = Integer.MAX_VALUE;
        for (int code = 0; code < 16; code++) {
            int diff = Math.abs(FRS_HZ[code] - hz);
            if (diff < bestDiff) { bestDiff = diff; best = code; }
        }
        connection.sendCommand(CMD_PLL, new byte[] {(byte) best});
    }

    /**
     * Booster soft start ({@code BTST}).
     *
     * @param a  phase A byte
     * @param b  phase B byte
     * @param c1 phase C1 byte
     * @param c2 phase C2 byte
     * @throws IOException on a bus error
     */
    public void setSoftStart(int a, int b, int c1, int c2) throws IOException {
        connection.sendCommand(CMD_BTST, new byte[] {(byte) a, (byte) b, (byte) c1, (byte) c2});
    }

    /**
     * VCOM and data interval ({@code CDI}, two parameter bytes; BDZ and N2OCP
     * stay 0).
     *
     * @param cdi      interval code, 0..15 (0b0111 = 10 hsync, the default)
     * @param border   border LUT selection BDV, 0..3
     * @param polarity data polarity DDX, 0..3; the framebuffer mapping assumes
     *                 1, changing it is the caller's responsibility
     * @throws IOException on a bus error
     */
    public void setInterval(int cdi, int border, int polarity) throws IOException {
        connection.sendCommand(CMD_CDI,
            new byte[] {(byte) (((border & 3) << 4) | (polarity & 3)), (byte) (cdi & 0x0F)});
    }

    /**
     * Temperature sensor source ({@code TSE}): internal (default) or external LM75.
     *
     * @param external {@code true} selects the external sensor
     * @param offset   temperature offset, -8..+7 degrees Celsius
     * @throws IOException on a bus error
     */
    public void setTemperatureSensor(boolean external, int offset) throws IOException {
        connection.sendCommand(CMD_TSE,
            new byte[] {(byte) ((external ? 0x80 : 0x00) | (offset & 0x0F))});
    }

    /**
     * Load user waveform tables and select them ({@code PSR.REG = 1}).
     * Lengths: 61, 43, 61, 61, 61, 43 bytes. KWR uses lutC, lutKW (red), lutWK
     * (white) and lutKK (black). Any table may be {@code null} to leave it alone.
     *
     * @param lutC  VCOM LUT
     * @param lutWW white-to-white LUT
     * @param lutKW black-to-white (red in KWR) LUT
     * @param lutWK white-to-black LUT
     * @param lutKK black-to-black LUT
     * @param lutBD border LUT
     * @throws IOException on a bus error
     */
    public void writeLut(byte[] lutC, byte[] lutWW, byte[] lutKW, byte[] lutWK, byte[] lutKK,
                         byte[] lutBD) throws IOException {
        int[] cmds = {CMD_LUTC, CMD_LUTWW, CMD_LUTKW, CMD_LUTWK, CMD_LUTKK, CMD_LUTBD};
        byte[][] tables = {lutC, lutWW, lutKW, lutWK, lutKK, lutBD};
        for (int i = 0; i < cmds.length; i++) {
            if (tables[i] != null) connection.sendCommand(cmds[i], tables[i]);
        }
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
     * Read {@code FLG}: bit 6 PTL_FLAG, 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag,
     * 2 PON, 1 POF, 0 BUSY_N.
     *
     * @return the status byte (0..255)
     * @throws IOException on a bus error
     */
    public int readStatus() throws IOException {
        return read(CMD_FLG, 1)[0] & 0xFF;
    }

    /**
     * Read the internal temperature sensor ({@code TSC}).
     *
     * @return signed degrees Celsius
     * @throws IOException on a bus error
     */
    public int readTemperature() throws IOException {
        return read(CMD_TSC, 2)[0]; // signed byte
    }

    /**
     * Read {@code REV} (7 bytes).
     *
     * @return {@code {prodRev, lutRev, chipRev}} as integers
     * @throws IOException on a bus error
     */
    public int[] readRevision() throws IOException {
        byte[] b = read(CMD_REV, 7);
        return new int[] {
            ((b[0] & 0xFF) << 16) | ((b[1] & 0xFF) << 8) | (b[2] & 0xFF),
            ((b[3] & 0xFF) << 16) | ((b[4] & 0xFF) << 8) | (b[5] & 0xFF),
            b[6] & 0xFF};
    }

    /**
     * Read the measured VCOM ({@code VV}).
     *
     * @return volts, -0.10 V - 0.05 V x VV[6:0]
     * @throws IOException on a bus error
     */
    public double readVcom() throws IOException {
        return -0.10 - 0.05 * (read(CMD_VV, 1)[0] & 0x7F);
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
