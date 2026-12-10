package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * SSD1327 128 x 128 16-gray OLED controller-driver — minimal driver (I2C).
 *
 * <p>Drives a 4-bit gray-scale SSD1327 OLED panel (e.g. a 1.5" 128 x 128 module) over I2C at {@code 0x3C}
 * (SA0 = VSS) or {@code 0x3D} (SA0 = VCI). The OLED supply VCC (8-18 V) is external.
 *
 * <p>All drawing goes into a framebuffer of {@code (width / 2) * height} bytes in RAM order (row-major; one byte
 * holds two horizontally adjacent pixels, the LOW nibble is the left pixel). A pixel value 0..15 is the gray-scale
 * table index (0 = off, 15 = brightest). {@link #show()} sends it to the display RAM. The initialisation follows the
 * datasheet power-on flow: reset, 300 ms wait, setup stream, RAM clear, display on + 200 ms.
 *
 * <p>The same driver runs over 4-wire SPI as {@link SSD1327SpiMinimal} / {@link SSD1327SpiFull}.
 */
public class SSD1327Minimal {

    public static final int WIDTH = 128;
    public static final int HEIGHT = 128;
    public static final int GRAY_MIN = 0;
    public static final int GRAY_MAX = 15;
    /** Largest write in bytes including the control byte (the 32-byte limit of some I2C layers). */
    public static final int I2C_CHUNK = MonoOledI2cBus.CHUNK;

    protected static final int CMD_COLUMN = 0x15;
    protected static final int CMD_ROW = 0x75;
    protected static final int CMD_CONTRAST = 0x81;
    protected static final int CMD_REMAP = 0xA0;
    protected static final int CMD_START_LINE = 0xA1;
    protected static final int CMD_OFFSET = 0xA2;
    protected static final int CMD_MODE_NORMAL = 0xA4;
    protected static final int CMD_MULTIPLEX = 0xA8;
    protected static final int CMD_FUNCTION_A = 0xAB;
    protected static final int CMD_DISPLAY_OFF = 0xAE;
    protected static final int CMD_DISPLAY_ON = 0xAF;
    protected static final int CMD_PHASE = 0xB1;
    protected static final int CMD_CLOCK = 0xB3;
    protected static final int CMD_GPIO = 0xB5;
    protected static final int CMD_PRECHARGE2 = 0xB6;
    protected static final int CMD_GRAY_TABLE = 0xB8;
    protected static final int CMD_GRAY_LINEAR = 0xB9;
    protected static final int CMD_PRECHARGE_V = 0xBC;
    protected static final int CMD_VCOMH = 0xBE;
    protected static final int CMD_FUNCTION_B = 0xD5;
    protected static final int CMD_LOCK = 0xFD;

    protected final MonoOledBus bus;
    protected final int width;
    protected final int height;
    protected final int rowBytes;
    protected final byte[] fb;
    protected int remap;
    protected boolean deep;
    protected boolean secondPrecharge;
    protected boolean extVsl;

    /**
     * Construct the driver and run the initialisation sequence (about 500 ms).
     *
     * @param connection connection at 0x3C or 0x3D
     * @param width      visible columns, even, 2..128
     * @param height     rows, 16..128
     * @param remap      value for the {@code 0xA0} re-map command ({@code 0x00} is the chip's reset value)
     * @throws IllegalArgumentException if width or height is out of range
     * @throws IOException              if a transfer fails
     */
    public SSD1327Minimal(Connection connection, int width, int height, int remap) throws IOException {
        this(new MonoOledI2cBus(connection), width, height, remap);
    }

    /** Construct with the defaults 128 x 128 and the reset-value remap. */
    public SSD1327Minimal(Connection connection) throws IOException {
        this(connection, 128, HEIGHT, 0x00);
    }

    /** Construct on an explicit transport (used by the SPI classes). */
    protected SSD1327Minimal(MonoOledBus bus, int width, int height, int remap) throws IOException {
        if (width < 2 || width > WIDTH || width % 2 != 0) throw new IllegalArgumentException("width must be even, 2..128");
        if (height < 16 || height > HEIGHT) throw new IllegalArgumentException("height must be 16..128");
        this.bus = bus;
        this.width = width;
        this.height = height;
        this.rowBytes = width / 2;
        this.fb = new byte[rowBytes * height];
        this.remap = remap & 0xFF;
        initSequence();
    }

    /** @return the visible columns of the framebuffer */
    public int width() {
        return width;
    }

    /** @return the rows of the framebuffer */
    public int height() {
        return height;
    }

    /**
     * Fill the framebuffer with a gray level. Call {@link #show()} to update the panel.
     *
     * @param gray gray level 0..15
     */
    public void clear(int gray) {
        int g = gray & 0x0F;
        java.util.Arrays.fill(fb, (byte) (g | (g << 4)));
    }

    /** Fill the framebuffer with gray level 0. */
    public void clear() {
        clear(0);
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *
     * @param x    column, 0 .. width - 1
     * @param y    row, 0 .. height - 1
     * @param gray gray level 0..15
     */
    public void setPixel(int x, int y, int gray) {
        if (x < 0 || y < 0 || x >= width || y >= height) return;
        int i = y * rowBytes + (x >> 1);
        int g = gray & 0x0F;
        if ((x & 1) != 0) {
            fb[i] = (byte) ((fb[i] & 0x0F) | (g << 4));
        } else {
            fb[i] = (byte) ((fb[i] & 0xF0) | g);
        }
    }

    /** Set one pixel to gray level 15. */
    public void setPixel(int x, int y) {
        setPixel(x, y, GRAY_MAX);
    }

    /**
     * Write the whole framebuffer to the display RAM (column and row window, then {@code width / 2 * height} data
     * bytes).
     *
     * @throws IOException if a transfer fails
     */
    public void show() throws IOException {
        setWindow(0, rowBytes - 1, 0, height - 1);
        bus.writeData(fb, 0, fb.length);
    }

    // ---- internals ------------------------------------------------------------------------

    protected static void sleepMs(long ms) throws IOException {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }

    protected void command(int... values) throws IOException {
        byte[] b = new byte[values.length];
        for (int i = 0; i < values.length; i++) b[i] = (byte) values[i];
        bus.writeCommands(b);
    }

    protected void setWindow(int col0, int col1, int row0, int row1) throws IOException {
        command(CMD_COLUMN, col0, col1, CMD_ROW, row0, row1);
    }

    /** Datasheet power-on flow: reset, wait, setup stream, RAM clear, display on. */
    private void initSequence() throws IOException {
        bus.hardwareReset();
        sleepMs(300);
        command(CMD_LOCK, 0x12,
                CMD_DISPLAY_OFF,
                CMD_MULTIPLEX, height - 1,
                CMD_START_LINE, 0x00,
                CMD_OFFSET, 0x00,
                CMD_REMAP, remap,
                CMD_FUNCTION_A, 0x01,
                CMD_CONTRAST, 0x7F,
                CMD_PHASE, 0x74,
                CMD_CLOCK, 0x00,
                CMD_GRAY_LINEAR,
                CMD_PRECHARGE_V, 0x05,
                CMD_VCOMH, 0x05,
                CMD_MODE_NORMAL);
        show(); // the framebuffer is still zero: this is the RAM clear
        command(CMD_DISPLAY_ON);
        sleepMs(200);
    }
}
