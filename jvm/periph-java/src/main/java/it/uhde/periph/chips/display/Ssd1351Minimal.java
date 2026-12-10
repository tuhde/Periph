package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;

/**
 * SSD1351 128 x 128 RGB OLED controller — minimal driver.
 *
 * <p>Drives a 128 x 128 (or 128 x 96) 65k-colour OLED over 4-wire SPI
 * (write-only). The picture is kept in a width x height RGB565 framebuffer
 * (32 768 bytes at 128 x 128, high byte first) and sent to the display RAM by
 * {@link #show()}.
 *
 * <p>The connection is a {@link DisplayConn} with no BUSY pin (see {@code
 * specs/transport_display.md}). Unlike the SSD1331 the SSD1351 takes command
 * parameters with D/C# high, so the driver sends {@code sendCommand(cmd,
 * params)} and writes RAM as {@code sendCommand(0x5C, pixels)}. After reset the
 * commands {@code 0xA2, 0xB1, 0xB3, 0xBB, 0xBE} are locked; the initialisation
 * unlocks them.
 */
public class Ssd1351Minimal {

    public static final int WIDTH = 128;
    public static final int HEIGHT = 128;
    public static final int BUFFER_SIZE = WIDTH * HEIGHT * 2;

    public static final int BLACK = 0x0000;
    public static final int WHITE = 0xFFFF;
    public static final int RED = 0xF800;
    public static final int GREEN = 0x07E0;
    public static final int BLUE = 0x001F;
    public static final int YELLOW = 0xFFE0;
    public static final int CYAN = 0x07FF;
    public static final int MAGENTA = 0xF81F;

    protected static final int CMD_COLUMN = 0x15;
    protected static final int CMD_ROW = 0x75;
    protected static final int CMD_WRITE_RAM = 0x5C;
    protected static final int CMD_REMAP = 0xA0;
    protected static final int CMD_START_LINE = 0xA1;
    protected static final int CMD_OFFSET = 0xA2;
    protected static final int CMD_MODE_NORMAL = 0xA6;
    protected static final int CMD_FUNCTION = 0xAB;
    protected static final int CMD_DISPLAY_OFF = 0xAE;
    protected static final int CMD_DISPLAY_ON = 0xAF;
    protected static final int CMD_PHASE = 0xB1;
    protected static final int CMD_CLOCK = 0xB3;
    protected static final int CMD_VSL = 0xB4;
    protected static final int CMD_GPIO = 0xB5;
    protected static final int CMD_PRECHARGE2 = 0xB6;
    protected static final int CMD_GRAY_TABLE = 0xB8;
    protected static final int CMD_GRAY_LINEAR = 0xB9;
    protected static final int CMD_PRECHARGE_V = 0xBB;
    protected static final int CMD_VCOMH = 0xBE;
    protected static final int CMD_CONTRAST = 0xC1;
    protected static final int CMD_MASTER = 0xC7;
    protected static final int CMD_MUX = 0xCA;
    protected static final int CMD_LOCK = 0xFD;
    protected static final int CMD_SCROLL_SETUP = 0x96;
    protected static final int CMD_SCROLL_STOP = 0x9E;
    protected static final int CMD_SCROLL_START = 0x9F;

    protected final DisplayConn connection;
    protected final int width;
    protected final int height;
    protected final byte[] fb;
    protected int remap;
    protected boolean deep;

    /**
     * Pack 8-bit R, G, B into RGB565.
     *
     * @param r red 0..255
     * @param g green 0..255
     * @param b blue 0..255
     * @return the RGB565 value
     */
    public static int rgb(int r, int g, int b) {
        return ((r & 0xF8) << 8) | ((g & 0xFC) << 3) | ((b & 0xFF) >> 3);
    }

    /**
     * Construct the 128 x 128 driver with the default re-map {@code 0x44}.
     *
     * @param connection display connection (no BUSY pin)
     * @throws IOException if the bus fails
     */
    public Ssd1351Minimal(DisplayConn connection) throws IOException {
        this(connection, WIDTH, HEIGHT, 0x44);
    }

    /**
     * Construct the driver and run the initialisation sequence: hardware reset
     * (100 ms settle), unlock, display off, multiplex height, start line and
     * offset 0, re-map, linear gray table, contrast {@code 8A 51 8A}, master
     * contrast 15, normal display, display RAM cleared, display on, 200 ms wait.
     * The framebuffer is cleared to black.
     *
     * @param connection display connection (no BUSY pin)
     * @param width      visible columns 1..128
     * @param height     visible rows 16..128 (96 for the 1.27inch module)
     * @param remap      re-map / colour depth byte ({@code 0x44}: 65k, colour sequence swapped)
     * @throws IOException              if the bus fails
     * @throws IllegalArgumentException if width or height is out of range
     */
    public Ssd1351Minimal(DisplayConn connection, int width, int height, int remap) throws IOException {
        if (width < 1 || width > 128) throw new IllegalArgumentException("width must be 1..128");
        if (height < 16 || height > 128) throw new IllegalArgumentException("height must be 16..128");
        this.connection = connection;
        this.width = width;
        this.height = height;
        this.remap = remap & 0xFF;
        this.fb = new byte[width * height * 2];
        initSequence();
    }

    /** @return visible columns */
    public int width() { return width; }

    /** @return visible rows */
    public int height() { return height; }

    /**
     * Fill the framebuffer with one RGB565 colour. The display is unchanged
     * until {@link #show()}.
     *
     * @param color RGB565 colour
     */
    public void clear(int color) {
        byte hi = (byte) (color >> 8);
        byte lo = (byte) color;
        for (int i = 0; i < fb.length; i += 2) {
            fb[i] = hi;
            fb[i + 1] = lo;
        }
    }

    /**
     * Set one framebuffer pixel. Out-of-range coordinates are ignored.
     *
     * @param x     column
     * @param y     row
     * @param color RGB565 colour
     */
    public void setPixel(int x, int y, int color) {
        if (x < 0 || y < 0 || x >= width || y >= height) return;
        int i = (y * width + x) * 2;
        fb[i] = (byte) (color >> 8);
        fb[i + 1] = (byte) color;
    }

    /**
     * Send the whole framebuffer to the display RAM: the column and row windows,
     * then one Write RAM ({@code 0x5C}) command with the framebuffer.
     *
     * @throws IOException if the bus fails
     */
    public void show() throws IOException {
        window(0, 0, width - 1, height - 1);
        connection.sendCommand(CMD_WRITE_RAM, fb);
    }

    /**
     * Switch the display on ({@code 0xAF}); the RAM content is shown.
     *
     * @throws IOException if the bus fails
     */
    public void displayOn() throws IOException { cmd(CMD_DISPLAY_ON); }

    /**
     * Switch the display off ({@code 0xAE}); the RAM content is kept.
     *
     * @throws IOException if the bus fails
     */
    public void displayOff() throws IOException { cmd(CMD_DISPLAY_OFF); }

    /** Send one command with its parameters (parameters with D/C# high). */
    protected void cmd(int command, int... params) throws IOException {
        byte[] p = new byte[params.length];
        for (int i = 0; i < p.length; i++) p[i] = (byte) params[i];
        connection.sendCommand(command & 0xFF, p);
    }

    protected void window(int x0, int y0, int x1, int y1) throws IOException {
        cmd(CMD_COLUMN, x0, x1);
        cmd(CMD_ROW, y0, y1);
    }

    private void initSequence() throws IOException {
        connection.reset();
        connection.delay(100);
        cmd(CMD_LOCK, 0x12);
        cmd(CMD_LOCK, 0xB1);
        cmd(CMD_DISPLAY_OFF);
        cmd(CMD_MUX, height - 1);
        cmd(CMD_START_LINE, 0x00);
        cmd(CMD_OFFSET, 0x00);
        cmd(CMD_REMAP, remap);
        cmd(CMD_GRAY_LINEAR);
        cmd(CMD_CONTRAST, 0x8A, 0x51, 0x8A);
        cmd(CMD_MASTER, 0x0F);
        cmd(CMD_MODE_NORMAL);
        window(0, 0, 127, 127);
        byte[] zeros = new byte[2048];
        connection.sendCommand(CMD_WRITE_RAM, zeros);
        for (int i = 1; i < 16; i++) connection.sendData(zeros);
        cmd(CMD_DISPLAY_ON);
        connection.delay(200);
    }
}
