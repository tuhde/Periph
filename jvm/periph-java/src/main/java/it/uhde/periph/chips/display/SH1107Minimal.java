package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * SH1107 128 x 128 OLED controller-driver — minimal driver (I2C).
 *
 * <p>Drives a monochrome SH1107 OLED panel (typically a 1.5" 128 x 128 module) over I2C at {@code 0x3C} (SA0 = VSS)
 * or {@code 0x3D} (SA0 = VDD1). The chip has 128 RAM columns and 16 pages, so there is no column offset.
 *
 * <p>All drawing goes into a framebuffer of {@code width * height / 8} bytes (page-major, bit 0 = top pixel of the
 * page); {@link #show()} sends it page by page (page addressing) or column by column (vertical addressing, see
 * {@code SH1107Full.setAddressingMode}). The initialisation follows the datasheet power-on flow: setup stream
 * with the display off, DC-DC configured, RAM cleared, display on + 100 ms.
 *
 * <p>The same driver runs over 4-wire SPI as {@link SH1107SpiMinimal} / {@link SH1107SpiFull}.
 */
public class SH1107Minimal {

    public static final int WIDTH = 128;
    public static final int HEIGHT = 128;
    /** Largest write in bytes including the control byte (the 32-byte limit of some I2C layers). */
    public static final int I2C_CHUNK = MonoOledI2cBus.CHUNK;

    protected static final int CMD_COL_LO = 0x00;       // | A[3:0]
    protected static final int CMD_COL_HI = 0x10;       // | A[7:4]
    protected static final int CMD_ADDRESSING = 0x20;   // | mode (0 page, 1 vertical)
    protected static final int CMD_START_LINE = 0xDC;
    protected static final int CMD_CONTRAST = 0x81;
    protected static final int CMD_SEG_REMAP = 0xA0;    // | ADC
    protected static final int CMD_ALL_ON = 0xA4;       // | 1
    protected static final int CMD_INVERT = 0xA6;       // | 1
    protected static final int CMD_MULTIPLEX = 0xA8;
    protected static final int CMD_DCDC = 0xAD;
    protected static final int CMD_DISPLAY = 0xAE;      // | 1
    protected static final int CMD_PAGE = 0xB0;         // | A[3:0]
    protected static final int CMD_SCAN = 0xC0;         // | (scan << 3)
    protected static final int CMD_OFFSET = 0xD3;
    protected static final int CMD_CLOCK = 0xD5;
    protected static final int CMD_PRECHARGE = 0xD9;
    protected static final int CMD_VCOM = 0xDB;

    protected final MonoOledBus bus;
    protected final int width;
    protected final int height;
    protected final int pages;
    protected boolean vertical;
    protected final MonoFramebuffer canvas;
    protected boolean dcdc;
    protected int adc;
    protected int scan;

    /**
     * Construct the driver and run the initialisation sequence (about 150 ms).
     *
     * @param connection   connection at 0x3C or 0x3D
     * @param width        visible columns, 1..128
     * @param height       rows, a multiple of 8, 8..128
     * @param internalDcdc true for the internal charge pump, false for an external VPP
     * @throws IllegalArgumentException if width or height is out of range
     * @throws IOException              if a transfer fails
     */
    public SH1107Minimal(Connection connection, int width, int height, boolean internalDcdc)
            throws IOException {
        this(new MonoOledI2cBus(connection), width, height, internalDcdc);
    }

    /** Construct with the defaults 128 x 128 and the internal DC-DC. */
    public SH1107Minimal(Connection connection) throws IOException {
        this(connection, 128, HEIGHT, true);
    }

    /** Construct on an explicit transport (used by the SPI classes). */
    protected SH1107Minimal(MonoOledBus bus, int width, int height, boolean internalDcdc)
            throws IOException {
        if (width < 1 || width > WIDTH) throw new IllegalArgumentException("width must be 1..128");
        if (height < 8 || height > HEIGHT || height % 8 != 0) {
            throw new IllegalArgumentException("height must be a multiple of 8, 8..128");
        }
        this.bus = bus;
        this.width = width;
        this.height = height;
        this.pages = height / 8;
        this.dcdc = internalDcdc;
        this.canvas = new MonoFramebuffer(width, height);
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

    /** Zero the framebuffer. Call {@link #show()} to update the panel. */
    public void clear() {
        canvas.clear();
    }

    /**
     * Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *
     * @param x  column, 0 .. width - 1
     * @param y  row, 0 .. height - 1
     * @param on true to set the pixel, false to clear it
     */
    public void setPixel(int x, int y, boolean on) {
        canvas.setPixel(x, y, on);
    }

    /** Set one pixel in the framebuffer. */
    public void setPixel(int x, int y) {
        setPixel(x, y, true);
    }

    /**
     * Write the whole framebuffer to the display RAM (page addressing: page + column command, then {@code width} data
     * bytes per page; vertical addressing: a column command per column, then that column's {@code height / 8} bytes).
     *
     * @throws IOException if a transfer fails
     */
    public void show() throws IOException {
        if (vertical) {
            byte[] cols = canvas.transposed();
            for (int x = 0; x < width; x++) {
                bus.writeCommands(addressBytes(0, x));
                bus.writeData(cols, x * pages, pages);
            }
            return;
        }
        for (int page = 0; page < pages; page++) showPage0(page);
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

    protected byte[] addressBytes(int page, int column) {
        return new byte[] {(byte) (CMD_PAGE | (page & 0x0F)), (byte) (CMD_COL_LO | (column & 0x0F)),
                           (byte) (CMD_COL_HI | ((column >> 4) & 0x0F))};
    }

    protected void showPage0(int page) throws IOException {
        bus.writeCommands(addressBytes(page, 0));
        bus.writeData(canvas.data(), page * width, width);
    }

    /** Datasheet power-on flow: setup stream, DC-DC, RAM clear, display on. */
    private void initSequence() throws IOException {
        bus.hardwareReset();
        sleepMs(1);
        command(CMD_DISPLAY,
                CMD_CLOCK, 0x50,
                CMD_MULTIPLEX, height - 1,
                CMD_OFFSET, 0x00,
                CMD_START_LINE, 0x00,
                CMD_SEG_REMAP | adc,
                CMD_SCAN | (scan << 3),
                CMD_CONTRAST, 0x80,
                CMD_PRECHARGE, 0x22,
                CMD_VCOM, 0x35,
                CMD_ADDRESSING,
                CMD_ALL_ON,
                CMD_INVERT);
        command(CMD_DCDC, dcdc ? 0x81 : 0x80);
        byte[] blank = new byte[WIDTH];
        for (int page = 0; page < HEIGHT / 8; page++) {
            bus.writeCommands(addressBytes(page, 0));
            bus.writeData(blank, 0, WIDTH);
        }
        command(CMD_DISPLAY | 1);
        sleepMs(100);
    }
}
