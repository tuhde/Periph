package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;
import java.util.Arrays;

/**
 * IL3820 black/white e-paper controller — minimal driver.
 *
 * <p>Drives an electrophoretic panel of up to 240 source x 320 gate outputs. The
 * driver keeps the picture in a framebuffer and sends it on {@link #show()},
 * which writes the RAM, loads the OTP waveform for 25 &deg;C (the chip has no
 * temperature sensor of its own) and runs a full display update.
 * {@code show()} blocks until BUSY is low again (several seconds). If the
 * module's OTP holds no usable waveform, use {@code IL3820Full.writeLut()} with
 * the vendor waveform.
 *
 * <p>The connection is a {@link DisplayConn}, which owns CS#, D/C#, RES# and BUSY
 * (see {@code specs/transport_display.md}). RES# and BUSY must be wired; BUSY is
 * active high and the SPI clock must not exceed 4 MHz. Give the connection a
 * reset pulse of at least 10 000 &micro;s. Every command is sent with the CS#
 * hold requested.
 */
public class IL3820Minimal {

    public static final int BLACK = 0;
    public static final int WHITE = 1;

    public static final int MAX_WIDTH = 240;
    public static final int MAX_HEIGHT = 320;

    protected static final int CMD_DRIVER_OUTPUT = 0x01;
    protected static final int CMD_GATE_VOLTAGE = 0x03;
    protected static final int CMD_SOURCE_VOLTAGE = 0x04;
    protected static final int CMD_NON_OVERLAP = 0x0B;
    protected static final int CMD_SOFT_START = 0x0C;
    protected static final int CMD_GATE_START = 0x0F;
    protected static final int CMD_DEEP_SLEEP = 0x10;
    protected static final int CMD_DATA_ENTRY = 0x11;
    protected static final int CMD_WRITE_TEMP = 0x1A;
    protected static final int CMD_LOAD_TEMP = 0x1D;
    protected static final int CMD_ACTIVATE = 0x20;
    protected static final int CMD_UPDATE_CTRL1 = 0x21;
    protected static final int CMD_UPDATE_CTRL2 = 0x22;
    protected static final int CMD_RAM = 0x24;
    protected static final int CMD_VCOM = 0x2C;
    protected static final int CMD_LUT = 0x32;
    protected static final int CMD_DUMMY_LINE = 0x3A;
    protected static final int CMD_GATE_WIDTH = 0x3B;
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
    protected final byte[] fb;
    protected byte[] userLut = null; // user waveform (30 bytes), null = OTP waveform
    protected boolean external = false;
    protected boolean initialDisplay = true;
    protected int updateCtrl1 = -1; // -1 = never written
    protected double temperature = 25.0;
    protected int gateStart = 0;
    protected boolean flipH = false;
    protected boolean flipV = false;
    protected int gateScan = 0;
    protected boolean asleep = false;

    /**
     * Construct a 240 x 320 driver with a 30 s BUSY timeout and run the
     * initialisation sequence.
     *
     * @param connection display connection
     * @throws IOException if the bus fails or BUSY never goes low
     */
    public IL3820Minimal(DisplayConn connection) throws IOException {
        this(connection, MAX_WIDTH, MAX_HEIGHT, 30_000L);
    }

    /**
     * Construct the driver and run the initialisation sequence. The panel picture
     * is left unchanged until {@link #show()}.
     *
     * @param connection    display connection
     * @param width         pixels per row, 1..240 (the row stride is ceil(width / 8))
     * @param height        rows, 16..320
     * @param busyTimeoutMs limit for every BUSY wait in milliseconds, {@code <= 0} for no limit
     * @throws IllegalArgumentException if width or height is out of range
     * @throws IOException if the bus fails or BUSY never goes low
     */
    public IL3820Minimal(DisplayConn connection, int width, int height, long busyTimeoutMs)
            throws IOException {
        if (width < 1 || width > MAX_WIDTH) {
            throw new IllegalArgumentException("width must be in 1.." + MAX_WIDTH);
        }
        if (height < 16 || height > MAX_HEIGHT) {
            throw new IllegalArgumentException("height must be in 16.." + MAX_HEIGHT);
        }
        this.connection = connection;
        this.width = width;
        this.height = height;
        this.rowBytes = (width + 7) / 8;
        this.size = rowBytes * height;
        this.busyTimeoutMs = busyTimeoutMs;
        this.fb = new byte[size];
        Arrays.fill(fb, (byte) 0xFF);
        initSequence();
    }

    /** @return panel width in pixels */
    public int width() { return width; }

    /** @return panel height in pixels */
    public int height() { return height; }

    /**
     * Fill the framebuffer with one colour. The panel is unchanged until
     * {@link #show()}.
     *
     * @param color {@link #WHITE} or {@link #BLACK}
     */
    public void clear(int color) {
        Arrays.fill(fb, color == WHITE ? (byte) 0xFF : (byte) 0x00);
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *
     * @param x     column, 0 &lt;= x &lt; width
     * @param y     row, 0 &lt;= y &lt; height
     * @param color {@link #BLACK} or {@link #WHITE}
     */
    public void setPixel(int x, int y, int color) {
        if (x < 0 || y < 0 || x >= width || y >= height) return;
        int index = y * rowBytes + (x >> 3);
        int mask = 0x80 >> (x & 7);
        if (color == WHITE) fb[index] |= (byte) mask; else fb[index] &= (byte) ~mask;
    }

    /**
     * Write the framebuffer to the controller RAM and run a full display update.
     * A sleeping controller is woken (hardware reset + initialisation) first.
     *
     * @throws IOException on a bus error or when a BUSY wait exceeds the timeout
     */
    public void show() throws IOException {
        if (asleep) wakeUp();
        writeWindow(0, rowBytes - 1, 0, height - 1);
        update();
    }

    /**
     * Enter deep sleep (the RAM is not retained). Only a hardware reset restores
     * communication; {@link #show()} and {@code IL3820Full.wake()} do that. The
     * panel keeps its image.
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
            throw new IOException("IL3820: BUSY did not go low within " + timeoutMs + " ms");
        }
    }

    protected void initSequence() throws IOException {
        connection.delay(10);
        connection.reset();
        waitReady(busyTimeoutMs);
        writeDriverOutput();
        command(CMD_GATE_VOLTAGE, 0xEA);
        command(CMD_SOURCE_VOLTAGE, 0x0A);
        command(CMD_DUMMY_LINE, 0x02);
        command(CMD_GATE_WIDTH, 0x08);
        command(CMD_BORDER, 0x33);
        writeDataEntry();
        setWindow(0, rowBytes - 1, 0, height - 1);
        setCounters(0, 0);
        if (updateCtrl1 >= 0) command(CMD_UPDATE_CTRL1, updateCtrl1);
        if (userLut != null) command(CMD_LUT, userLut);
    }

    protected void wakeUp() throws IOException {
        asleep = false;
        initSequence(); // a user waveform is sent again: the registers do not survive the reset
    }

    protected void deepSleep() throws IOException {
        // BUSY stays high until the next hardware reset, so there is no wait here
        command(CMD_DEEP_SLEEP, 0x01);
        asleep = true;
    }

    protected void writeDriverOutput() throws IOException {
        int last = height - 1;
        command(CMD_DRIVER_OUTPUT, last & 0xFF, last >> 8, gateScan);
        if (gateStart != 0) command(CMD_GATE_START, gateStart & 0xFF, gateStart >> 8);
    }

    protected void writeDataEntry() throws IOException {
        // AM = 0 (X first); ID1/ID0 = Y/X increment, cleared when mirrored
        int entry = 0x03;
        if (flipH) entry &= ~0x01;
        if (flipV) entry &= ~0x02;
        command(CMD_DATA_ENTRY, entry);
    }

    private int ramX(int columnByte) {
        return flipH ? rowBytes - 1 - columnByte : columnByte;
    }

    private int ramY(int row) {
        return flipV ? height - 1 - row : row;
    }

    protected void setWindow(int bx0, int bx1, int y0, int y1) throws IOException {
        int ys = ramY(y0);
        int ye = ramY(y1);
        command(CMD_RAM_X, ramX(bx0), ramX(bx1));
        command(CMD_RAM_Y, ys & 0xFF, ys >> 8, ye & 0xFF, ye >> 8);
    }

    protected void setCounters(int columnByte, int row) throws IOException {
        int y = ramY(row);
        command(CMD_COUNTER_X, ramX(columnByte));
        command(CMD_COUNTER_Y, y & 0xFF, y >> 8);
    }

    // The window's bytes of the framebuffer, always as a copy.
    private byte[] windowBytes(int bx0, int bx1, int y0, int y1) {
        int count = bx1 - bx0 + 1;
        byte[] out = new byte[count * (y1 - y0 + 1)];
        for (int row = y0; row <= y1; row++) {
            System.arraycopy(fb, row * rowBytes + bx0, out, (row - y0) * count, count);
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
        command(CMD_RAM, windowBytes(bx0, bx1, y0, y1));
    }

    private void run(int stages) throws IOException {
        command(CMD_UPDATE_CTRL2, stages);
        command(CMD_ACTIVATE);
        waitReady(busyTimeoutMs);
    }

    protected void update() throws IOException {
        if (userLut == null) {
            // 0xFF: clock, charge pump, load temperature, load LUT, initial display, pattern
            // display, charge pump off, clock off; 0xF7 skips the initial display
            if (external) {
                command(CMD_LOAD_TEMP);
                waitReady(busyTimeoutMs);
            } else {
                int value = ((int) (temperature * 16 + 2048.5) - 2048) & 0xFFF;
                command(CMD_WRITE_TEMP, (value >> 4) & 0xFF, (value & 0x0F) << 4);
            }
            run(initialDisplay ? 0xFF : 0xF7);
        } else {
            run(0xC0);
            run(initialDisplay ? 0x0C : 0x04);
            run(0x03);
        }
        // history buffer sync (assumed, see the spec): write the frame a second time
        writeWindow(0, rowBytes - 1, 0, height - 1);
    }
}
