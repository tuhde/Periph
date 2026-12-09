package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;
import java.util.Arrays;

/**
 * SSD1677 black/white/red e-paper controller — minimal driver.
 *
 * <p>Drives an electrophoretic panel of up to 960 source x 680 gate outputs
 * (default 800 x 480). The
 * driver keeps the picture in framebuffers and sends it on {@link #show()},
 * which writes both RAM planes and runs a full update ({@code 0x22} +
 * {@code 0x20}) with the OTP waveform. {@code show()} blocks until BUSY is low
 * again (several seconds, longer for three-colour panels).
 *
 * <p>The connection is a {@link DisplayConn}, which owns CS#, D/C#, RES# and BUSY
 * (see {@code specs/transport_display.md}). RES# and BUSY must be wired; BUSY is
 * active high. Give the connection a reset pulse of at least 10 000 &micro;s.
 * Every command is sent with the CS# hold requested.
 */
public class SSD1677Minimal {

    public static final int BLACK = 0;
    public static final int WHITE = 1;
    public static final int RED = 2;

    public static final int MODE_COLOR = 0;
    public static final int MODE_BW = 1;

    public static final int MAX_WIDTH = 960;
    public static final int MAX_HEIGHT = 680;

    protected static final int CMD_DRIVER_OUTPUT = 0x01;
    protected static final int CMD_GATE_VOLTAGE = 0x03;
    protected static final int CMD_SOURCE_VOLTAGE = 0x04;
    protected static final int CMD_SOFT_START = 0x0C;
    protected static final int CMD_DEEP_SLEEP = 0x10;
    protected static final int CMD_DATA_ENTRY = 0x11;
    protected static final int CMD_SW_RESET = 0x12;
    protected static final int CMD_TEMP_SENSOR = 0x18;
    protected static final int CMD_WRITE_TEMP = 0x1A;
    protected static final int CMD_ACTIVATE = 0x20;
    protected static final int CMD_UPDATE_CTRL2 = 0x22;
    protected static final int CMD_RAM_BW = 0x24;
    protected static final int CMD_RAM_RED = 0x26;
    protected static final int CMD_VCOM = 0x2C;
    protected static final int CMD_LUT = 0x32;
    protected static final int CMD_BORDER = 0x3C;
    protected static final int CMD_RAM_X = 0x44;
    protected static final int CMD_RAM_Y = 0x45;
    protected static final int CMD_COUNTER_X = 0x4E;
    protected static final int CMD_COUNTER_Y = 0x4F;

    protected final DisplayConn connection;
    protected final int width;
    protected final int height;
    protected final int rowBytes;
    protected final int size;
    protected final long busyTimeoutMs;
    protected final byte[] bw;
    protected byte[] red; // null until the first red pixel
    protected int mode = MODE_COLOR;
    protected boolean userLut = false;
    protected boolean flipH = false;
    protected boolean flipV = false;
    protected int gateScan = 0;
    protected boolean asleep = false;

    /**
     * Construct an 800 x 480 driver with a 60 s BUSY timeout and run the
     * initialisation sequence.
     *
     * @param connection display connection
     * @throws IOException if the bus fails or BUSY never goes low
     */
    public SSD1677Minimal(DisplayConn connection) throws IOException {
        this(connection, 800, 480, 60_000L);
    }

    /**
     * Construct the driver and run the initialisation sequence. The panel picture
     * is left unchanged until {@link #show()}.
     *
     * @param connection    display connection
     * @param width         pixels per row, a multiple of 8, 8..960
     * @param height        rows, 1..680
     * @param busyTimeoutMs limit for every BUSY wait in milliseconds, {@code <= 0} for no limit
     * @throws IllegalArgumentException if width or height is out of range
     * @throws IOException if the bus fails or BUSY never goes low
     */
    public SSD1677Minimal(DisplayConn connection, int width, int height, long busyTimeoutMs)
            throws IOException {
        if (width < 8 || width > MAX_WIDTH || width % 8 != 0) {
            throw new IllegalArgumentException("width must be a multiple of 8 in 8.." + MAX_WIDTH);
        }
        if (height < 1 || height > MAX_HEIGHT) {
            throw new IllegalArgumentException("height must be in 1.." + MAX_HEIGHT);
        }
        this.connection = connection;
        this.width = width;
        this.height = height;
        this.rowBytes = width / 8;
        this.size = rowBytes * height;
        this.busyTimeoutMs = busyTimeoutMs;
        this.bw = new byte[size];
        Arrays.fill(bw, (byte) 0xFF);
        initSequence();
    }

    /** @return panel width in pixels */
    public int width() { return width; }

    /** @return panel height in pixels */
    public int height() { return height; }

    /**
     * Fill the framebuffers with one colour. The panel is unchanged until
     * {@link #show()}.
     *
     * @param color {@link #WHITE}, {@link #BLACK} or {@link #RED}
     */
    public void clear(int color) {
        Arrays.fill(bw, color == WHITE ? (byte) 0xFF : (byte) 0x00);
        if (color == RED) {
            red = new byte[size];
            Arrays.fill(red, (byte) 0xFF);
        } else if (red != null) {
            Arrays.fill(red, (byte) 0x00);
        }
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * The red plane is allocated on the first {@link #RED} pixel.
     *
     * @param x     column, 0 &lt;= x &lt; width
     * @param y     row, 0 &lt;= y &lt; height
     * @param color {@link #BLACK}, {@link #WHITE} or {@link #RED}
     */
    public void setPixel(int x, int y, int color) {
        if (x < 0 || y < 0 || x >= width || y >= height) return;
        int index = y * rowBytes + (x >> 3);
        int mask = 0x80 >> (x & 7);
        if (color == WHITE) bw[index] |= (byte) mask; else bw[index] &= (byte) ~mask;
        if (color == RED) {
            if (red == null) red = new byte[size];
            red[index] |= (byte) mask;
        } else if (red != null) {
            red[index] &= (byte) ~mask;
        }
    }

    /**
     * Write both planes to the controller RAM and run a full display update. A
     * sleeping controller is woken (hardware reset + initialisation) first.
     *
     * @throws IOException on a bus error or when a BUSY wait exceeds the timeout
     */
    public void show() throws IOException {
        if (asleep) wakeUp();
        writeWindow(0, rowBytes - 1, 0, height - 1);
        update();
    }

    /**
     * Enter deep sleep ({@code 0x10 0x03}; the controller RAM is lost). Only a hardware reset restores
     * communication; {@link #show()} and {@code SSD1677Full.wake()} do that. The
     * panel keeps its image and the framebuffers are kept.
     *
     * @throws IOException on a bus error
     */
    public void sleep() throws IOException {
        deepSleep();
    }

    // ---- internals ---------------------------------------------------------------------

    protected void command(int cmd, byte[] data) throws IOException {
        connection.sendCommand(cmd, data, true);
    }

    protected void command(int cmd, int... bytes) throws IOException {
        byte[] data = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) data[i] = (byte) bytes[i];
        command(cmd, data);
    }

    protected void waitReady(long timeoutMs) throws IOException {
        if (!connection.waitBusy(true, timeoutMs)) {
            throw new IOException("SSD1677: BUSY did not go low within " + timeoutMs + " ms");
        }
    }

    protected void initSequence() throws IOException {
        connection.delay(10);
        connection.reset();
        waitReady(busyTimeoutMs);
        command(CMD_SW_RESET);
        waitReady(busyTimeoutMs);
        connection.delay(10);
        writeDriverOutput();
        writeDataEntry();
        setWindow(0, rowBytes - 1, 0, height - 1);
        command(CMD_BORDER, 0x05);
        command(CMD_TEMP_SENSOR, 0x80);
        command(CMD_SOFT_START, 0xAE, 0xC7, 0xC3, 0xC0, 0x40);
        setCounters(0, 0);
        waitReady(busyTimeoutMs);
    }

    protected void wakeUp() throws IOException {
        asleep = false;
        userLut = false; // the waveform registers do not survive the reset
        initSequence();
    }

    protected void deepSleep() throws IOException {
        // BUSY stays high until the next hardware reset, so there is no wait here
        command(CMD_DEEP_SLEEP, 0x03);
        asleep = true;
    }

    protected void writeDriverOutput() throws IOException {
        int last = height - 1;
        command(CMD_DRIVER_OUTPUT, last & 0xFF, last >> 8, gateScan);
    }

    protected void writeDataEntry() throws IOException {
        // AM = 0 (X first); ID1/ID0 = Y/X increment, cleared when mirrored
        int entry = 0x03;
        if (flipH) entry &= ~0x01;
        if (flipV) entry &= ~0x02;
        command(CMD_DATA_ENTRY, entry);
    }

    // X addresses are pixels: the first pixel of the byte, or the last one when mirrored
    private int xStart(int columnByte) {
        return flipH ? width - 1 - 8 * columnByte : 8 * columnByte;
    }

    private int xEnd(int columnByte) {
        return flipH ? width - 1 - (8 * columnByte + 7) : 8 * columnByte + 7;
    }

    private int ramY(int row) {
        return flipV ? height - 1 - row : row;
    }

    protected void setWindow(int bx0, int bx1, int y0, int y1) throws IOException {
        int ys = ramY(y0);
        int ye = ramY(y1);
        int xs = xStart(bx0);
        int xe = xEnd(bx1);
        command(CMD_RAM_X, xs & 0xFF, xs >> 8, xe & 0xFF, xe >> 8);
        command(CMD_RAM_Y, ys & 0xFF, ys >> 8, ye & 0xFF, ye >> 8);
    }

    protected void setCounters(int columnByte, int row) throws IOException {
        int y = ramY(row);
        int x = xStart(columnByte);
        command(CMD_COUNTER_X, x & 0xFF, x >> 8);
        command(CMD_COUNTER_Y, y & 0xFF, y >> 8);
    }

    // The window's bytes of one plane, always as a copy.
    private byte[] windowBytes(byte[] plane, int bx0, int bx1, int y0, int y1) {
        int count = bx1 - bx0 + 1;
        byte[] out = new byte[count * (y1 - y0 + 1)];
        if (plane == null) return out;
        for (int row = y0; row <= y1; row++) {
            System.arraycopy(plane, row * rowBytes + bx0, out, (row - y0) * count, count);
        }
        if (flipH) {
            // X decrement mirrors the byte order only; the 8 pixels of a byte are mirrored here
            for (int i = 0; i < out.length; i++) {
                out[i] = (byte) (Integer.reverse(out[i] & 0xFF) >>> 24);
            }
        }
        return out;
    }

    protected void writeWindow(int bx0, int bx1, int y0, int y1) throws IOException {
        setCounters(bx0, y0);
        command(CMD_RAM_BW, windowBytes(bw, bx0, bx1, y0, y1));
        setCounters(bx0, y0);
        command(CMD_RAM_RED, windowBytes(red, bx0, bx1, y0, y1));
    }

    protected void update() throws IOException {
        // 0xF7 / 0xFF load temperature and OTP waveform; 0xC7 / 0xCF display only
        // and therefore keep a user waveform
        int sequence = userLut ? 0xC7 : 0xF7;
        if (mode == MODE_BW) sequence |= 0x08;
        command(CMD_UPDATE_CTRL2, sequence);
        command(CMD_ACTIVATE);
        waitReady(busyTimeoutMs);
    }
}
