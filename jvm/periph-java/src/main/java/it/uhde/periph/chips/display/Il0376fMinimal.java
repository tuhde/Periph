package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;
import java.util.Arrays;

/**
 * IL0376F black/white/red e-paper controller — minimal driver.
 *
 * <p>Drives a 200 x 300 (up to 200 source x 300 gate) black/white/red
 * electrophoretic panel (Waveshare 1.54inch e-Paper (B/C) V1 believed,
 * unverified; the datasheet is the Good Display IL0376F specification
 * 2016-04-07). The chip has no OTP waveform: the eight LUTs (VCOM1, White,
 * Black, Gray1, Gray2, VCOM2, Red0, Red1; 120 bytes) are a required argument
 * and are written after every reset. The driver keeps the picture in
 * framebuffers and sends it on {@link #show()}. Every update is
 * {@code DTM1 + DTM2 -> PON -> DRF -> POF}, waiting on BUSY_N (active low)
 * after each power/refresh step; {@code show()} blocks for the whole refresh
 * (no stated duration; not yet measured).
 *
 * <p>The connection is a {@link DisplayConn}, which owns CS#, D/C#, RES# and
 * BUSY_N (see {@code specs/transport_display.md}); SIMPLEX wiring is enough.
 *
 * <p>Pixel format: the black/white plane ({@code DTM1}) has 2 bits per pixel,
 * pixel 1 in D7:D6 (CDI.DDX = 1: {@code 00} black, {@code 01} Gray1,
 * {@code 10} Gray2, {@code 11} white); the red plane ({@code DTM2}) has 1 bit
 * per pixel (1 = red, assumed). A red pixel is stored as white in the
 * black/white plane plus a set red bit. The drive is per pixel value, not
 * NEW/OLD. Nothing here is verified on a panel; the waveform is the open
 * problem (see {@code specs/display/il0376f.md}).
 */
public class Il0376fMinimal {

    public static final int BLACK = 0;
    public static final int GRAY1 = 1;
    public static final int GRAY2 = 2;
    public static final int WHITE = 3;
    public static final int RED = 4;

    public static final int MODE_KW = 0;
    public static final int MODE_KWR = 1;

    public static final int MAX_WIDTH = 200;
    public static final int MAX_HEIGHT = 300;
    /** Waveform size: eight 15-byte LUTs for commands 0x20..0x27. */
    public static final int WAVEFORM_SIZE = 120;

    protected static final int CMD_PSR = 0x00;
    protected static final int CMD_PWR = 0x01;
    protected static final int CMD_POF = 0x02;
    protected static final int CMD_PON = 0x04;
    protected static final int CMD_BTST = 0x06;
    protected static final int CMD_DTM1 = 0x10;
    protected static final int CMD_DRF = 0x12;
    protected static final int CMD_DTM2 = 0x13;
    protected static final int CMD_LUT = 0x20;
    protected static final int CMD_PLL = 0x30;
    protected static final int CMD_TSC = 0x40;
    protected static final int CMD_TSE = 0x41;
    protected static final int CMD_CDI = 0x50;
    protected static final int CMD_LPD = 0x51;
    protected static final int CMD_TRES = 0x61;
    protected static final int CMD_REV = 0x70;
    protected static final int CMD_FLG = 0x71;
    protected static final int CMD_VV = 0x81;
    protected static final int CMD_VDCS = 0x82;

    protected final DisplayConn connection;
    protected final int width;
    protected final int height;
    protected final int bwRowBytes;
    protected final int redRowBytes;
    protected final int bwSize;
    protected final int redSize;
    protected final long busyTimeoutMs;
    protected final byte[] bw;
    protected byte[] red; // allocated by Il0376fFull.setMode(MODE_KWR)
    protected byte[] waveform;
    protected int mode = MODE_KW;
    protected int psr = 0xDF;
    protected byte[] pwr = {0x0F, 0x00, 0x08, 0x08};
    protected int cdi = 0x17;
    protected int tse = 0x80;
    protected int ddx = 1;
    protected boolean powered = false;
    protected boolean asleep = false;

    /**
     * Construct a 200 x 300 driver with a 30 s BUSY_N timeout and run the
     * initialisation sequence.
     *
     * @param connection display connection
     * @param waveform   the eight 15-byte LUTs in command order 0x20..0x27 (120 bytes; copied)
     * @throws IOException if the bus fails or BUSY_N never goes high
     */
    public Il0376fMinimal(DisplayConn connection, byte[] waveform) throws IOException {
        this(connection, waveform, MAX_WIDTH, MAX_HEIGHT, 30_000L);
    }

    /**
     * Construct the driver and run the initialisation sequence: hardware
     * reset, wait for BUSY_N, PSR {@code 0xDF} (K/W, scan up, shift right,
     * DC-DC on), PWR {@code 0F 00 08 08}, TRES, CDI {@code 0x17}, TSE
     * {@code 0x80} and the eight LUTs. The panel picture is left unchanged
     * until {@link #show()}.
     *
     * @param connection     display connection
     * @param waveform       the eight 15-byte LUTs in command order 0x20..0x27 (120 bytes; copied)
     * @param width          pixels per row, even, 2..200
     * @param height         rows, 1..300
     * @param busyTimeoutMs  limit for every BUSY_N wait in milliseconds,
     *                       {@code <= 0} for no limit (30 s is a good
     *                       default; the refresh has no stated duration)
     * @throws IllegalArgumentException if width, height or the waveform size is out of range
     * @throws IOException if the bus fails or BUSY_N never goes high
     */
    public Il0376fMinimal(DisplayConn connection, byte[] waveform, int width, int height,
                          long busyTimeoutMs) throws IOException {
        if (width < 2 || width > MAX_WIDTH || width % 2 != 0) {
            throw new IllegalArgumentException("width must be even in 2.." + MAX_WIDTH);
        }
        if (height < 1 || height > MAX_HEIGHT) {
            throw new IllegalArgumentException("height must be in 1.." + MAX_HEIGHT);
        }
        checkWaveform(waveform);
        this.connection = connection;
        this.waveform = waveform.clone();
        this.width = width;
        this.height = height;
        this.bwRowBytes = (width + 3) / 4;
        this.redRowBytes = (width + 7) / 8;
        this.bwSize = bwRowBytes * height;
        this.redSize = redRowBytes * height;
        this.busyTimeoutMs = busyTimeoutMs;
        this.bw = new byte[bwSize];
        Arrays.fill(bw, (byte) 0xFF);
        initSequence();
    }

    protected static void checkWaveform(byte[] waveform) {
        if (waveform == null || waveform.length != WAVEFORM_SIZE) {
            throw new IllegalArgumentException("waveform must be " + WAVEFORM_SIZE + " bytes");
        }
    }

    /** @return panel width in pixels */
    public int width() { return width; }

    /** @return panel height in pixels */
    public int height() { return height; }

    private int level(int color) {
        if (color == RED) return mode == MODE_KWR && red != null ? WHITE : BLACK;
        return color & 3;
    }

    /**
     * Fill the framebuffer with one colour. The panel is unchanged until
     * {@link #show()}.
     *
     * @param color {@link #WHITE}, {@link #GRAY1}, {@link #GRAY2} or {@link #BLACK};
     *              {@link #RED} in {@link #MODE_KWR} (black in {@link #MODE_KW})
     */
    public void clear(int color) {
        Arrays.fill(bw, (byte) (level(color) * 0x55));
        if (red != null) {
            Arrays.fill(red, color == RED && mode == MODE_KWR ? (byte) 0xFF : (byte) 0x00);
        }
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * {@link #RED} is drawn as black in {@link #MODE_KW}.
     *
     * @param x     column, 0 &lt;= x &lt; width
     * @param y     row, 0 &lt;= y &lt; height
     * @param color {@link #BLACK}, {@link #GRAY1}, {@link #GRAY2}, {@link #WHITE} or {@link #RED}
     */
    public void setPixel(int x, int y, int color) {
        if (x < 0 || y < 0 || x >= width || y >= height) return;
        boolean redOn = color == RED && mode == MODE_KWR && red != null;
        int index = y * bwRowBytes + (x >> 2);
        int shift = 6 - 2 * (x & 3);
        bw[index] = (byte) ((bw[index] & ~(3 << shift)) | (level(color) << shift));
        if (red != null) {
            int ri = y * redRowBytes + (x >> 3);
            int mask = 0x80 >> (x & 7);
            if (redOn) red[ri] |= (byte) mask; else red[ri] &= (byte) ~mask;
        }
    }

    /**
     * Write the planes to the controller and run a full display update:
     * DTM1, DTM2, PON, wait BUSY_N, DRF, wait BUSY_N, POF, wait BUSY_N. A
     * powered-down controller ({@link #sleep()}) is re-initialised (hardware
     * reset + LUTs) first.
     *
     * @throws IOException on a bus error or when a BUSY_N wait exceeds the timeout
     */
    public void show() throws IOException {
        if (asleep) wake();
        writePlanes();
        powerCycleRefresh();
    }

    /**
     * Power the controller off ({@code POF} if powered). The chip has no deep
     * sleep; the panel keeps its image. {@link #show()} and
     * {@code Il0376fFull.wake()} re-initialise (the LUT registers are lost on
     * a hardware reset).
     *
     * @throws IOException on a bus error
     */
    public void sleep() throws IOException {
        if (powered) powerOff();
        asleep = true;
    }

    protected void waitReady() throws IOException {
        if (!connection.waitBusy(false, busyTimeoutMs)) {
            throw new IOException("IL0376F: BUSY_N did not go high within " + busyTimeoutMs + " ms");
        }
    }

    protected void initSequence() throws IOException {
        powered = false;
        connection.reset();
        waitReady();
        connection.sendCommand(CMD_PSR, new byte[] {(byte) psr});
        connection.sendCommand(CMD_PWR, pwr.clone());
        connection.sendCommand(CMD_TRES, new byte[] {
            (byte) (width & 0xFE), (byte) ((height >> 8) & 1), (byte) (height & 0xFF)});
        connection.sendCommand(CMD_CDI, new byte[] {(byte) cdi});
        connection.sendCommand(CMD_TSE, new byte[] {(byte) tse});
        writeLuts();
    }

    /** The eight LUTs, commands 0x20..0x27, 15 bytes each. */
    protected void writeLuts() throws IOException {
        for (int i = 0; i < 8; i++) {
            connection.sendCommand(CMD_LUT + i, Arrays.copyOfRange(waveform, i * 15, (i + 1) * 15));
        }
    }

    protected void wake() throws IOException {
        asleep = false;
        initSequence();
    }

    protected void sendZeros(int total) throws IOException {
        byte[] zeros = new byte[512];
        while (total > 0) {
            int n = Math.min(total, zeros.length);
            connection.sendData(n == zeros.length ? zeros : Arrays.copyOf(zeros, n));
            total -= n;
        }
    }

    protected void sendInverted(byte[] plane, int from, int to) throws IOException {
        byte[] block = new byte[64];
        for (int i = from; i < to; i += block.length) {
            int n = Math.min(block.length, to - i);
            for (int k = 0; k < n; k++) block[k] = (byte) ~plane[i + k];
            connection.sendData(n == block.length ? block : Arrays.copyOf(block, n));
        }
    }

    protected void writePlanes() throws IOException {
        connection.sendCommand(CMD_DTM1, new byte[0]);
        if (ddx == 1) connection.sendData(bw); else sendInverted(bw, 0, bwSize);
        connection.sendCommand(CMD_DTM2, new byte[0]);
        if (red == null) sendZeros(redSize); else connection.sendData(red);
    }

    protected void powerCycleRefresh() throws IOException {
        powerOn();
        connection.sendCommand(CMD_DRF, new byte[0]);
        waitReady();
        powerOff();
    }

    protected void powerOn() throws IOException {
        connection.sendCommand(CMD_PON, new byte[0]);
        powered = true;
        waitReady();
    }

    protected void powerOff() throws IOException {
        connection.sendCommand(CMD_POF, new byte[0]);
        powered = false;
        waitReady();
    }
}
