package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import groovy.transform.Immutable
import groovy.transform.PackageScope
import it.uhde.periph.connection.DisplayConn
import it.uhde.periph.connection.PixelFormat
import java.io.IOException

/**
 * Shared base of the colour TFT controllers of the MIPI DCS command family —
 * minimal interface (see {@code specs/display/mipi_dcs_tft.md}).
 *
 * <p>Chip drivers extend this class; it is not used on its own. There is no
 * framebuffer: every drawing call writes straight to display RAM through an
 * address window.
 */
@CompileStatic
abstract class MipiTftMinimal {

    static final int BLACK = 0x0000
    static final int WHITE = 0xFFFF
    static final int RED = 0xF800
    static final int GREEN = 0x07E0
    static final int BLUE = 0x001F
    static final int YELLOW = 0xFFE0
    static final int CYAN = 0x07FF
    static final int MAGENTA = 0xF81F

    @PackageScope static final int CMD_SWRESET = 0x01
    @PackageScope static final int CMD_SLPIN = 0x10
    @PackageScope static final int CMD_SLPOUT = 0x11
    @PackageScope static final int CMD_PTLON = 0x12
    @PackageScope static final int CMD_NORON = 0x13
    @PackageScope static final int CMD_INVOFF = 0x20
    @PackageScope static final int CMD_INVON = 0x21
    @PackageScope static final int CMD_GAMSET = 0x26
    @PackageScope static final int CMD_DISPOFF = 0x28
    @PackageScope static final int CMD_DISPON = 0x29
    @PackageScope static final int CMD_CASET = 0x2A
    @PackageScope static final int CMD_RASET = 0x2B
    @PackageScope static final int CMD_RAMWR = 0x2C
    @PackageScope static final int CMD_PTLAR = 0x30
    @PackageScope static final int CMD_VSCRDEF = 0x33
    @PackageScope static final int CMD_TEOFF = 0x34
    @PackageScope static final int CMD_TEON = 0x35
    @PackageScope static final int CMD_MADCTL = 0x36
    @PackageScope static final int CMD_VSCSAD = 0x37
    @PackageScope static final int CMD_IDMOFF = 0x38
    @PackageScope static final int CMD_IDMON = 0x39
    @PackageScope static final int CMD_COLMOD = 0x3A
    @PackageScope static final int CMD_RDID1 = 0xDA

    private static final int[] ROTATION_BITS = [0x00, 0x60, 0xC0, 0xA0] as int[]

    /** Constants of one controller, supplied by the chip driver. */
    @Immutable(knownImmutables = ['format'])
    static class Config {
        int ramWidth
        int ramHeight
        PixelFormat format
        int colmod
        int resetWaitMs
        int swresetWaitMs
        int slpoutWaitMs
        int slpinWaitMs
    }

    @PackageScope final DisplayConn connection
    @PackageScope final Config config
    private final int panelWidth
    private final int panelHeight
    @PackageScope final int xOffset
    @PackageScope final int yOffset
    @PackageScope int rotation
    @PackageScope boolean bgr
    private final boolean mirrorX
    @PackageScope int width
    @PackageScope int height
    private int col
    private int row
    @PackageScope int scrollTop
    @PackageScope int scrollRows

    /**
     * Pack 8-bit R, G, B into RGB565.
     *
     * @param r red 0..255
     * @param g green 0..255
     * @param b blue 0..255
     * @return the RGB565 value
     */
    static int color565(int r, int g, int b) {
        return ((r & 0xF8) << 8) | ((g & 0xFC) << 3) | ((b & 0xFF) >> 3)
    }

    @PackageScope MipiTftMinimal(DisplayConn connection, Config config, int width, int height,
                   int xOffset, int yOffset, int rotation, boolean invert, boolean bgr) throws IOException {
        this(connection, config, width, height, xOffset, yOffset, rotation, invert, bgr, false)
    }

    /** As above; {@code mirrorX} flips the MX bit of MADCTL, for panels centred on the RAM width. */
    @PackageScope MipiTftMinimal(DisplayConn connection, Config config, int width, int height, int xOffset,
                   int yOffset, int rotation, boolean invert, boolean bgr, boolean mirrorX) throws IOException {
        if (width < 1 || height < 1 || xOffset < 0 || yOffset < 0
                || xOffset + width > config.ramWidth || yOffset + height > config.ramHeight) {
            throw new IllegalArgumentException("panel does not fit the controller RAM")
        }
        if (mirrorX && 2 * xOffset + width != config.ramWidth) {
            throw new IllegalArgumentException("mirrorX needs a panel centred on the RAM width")
        }
        checkRotation(rotation)
        this.connection = connection
        this.config = config
        this.panelWidth = width
        this.panelHeight = height
        this.xOffset = xOffset
        this.yOffset = yOffset
        this.bgr = bgr
        this.mirrorX = mirrorX
        applyRotation(rotation)
        connection.setBacklight(false)
        connection.reset()
        connection.delay(config.resetWaitMs)
        command(CMD_SWRESET)
        connection.delay(config.swresetWaitMs)
        command(CMD_SLPOUT)
        connection.delay(config.slpoutWaitMs)
        command(CMD_COLMOD, config.colmod)
        sendMadctl()
        command(invert ? CMD_INVON : CMD_INVOFF)
        initExtra()
        command(CMD_NORON)
        fill(BLACK)
        command(CMD_DISPON)
        connection.setBacklight(true)
    }

    /**
     * Vendor commands of a chip, sent during initialisation. The default sends
     * nothing.
     *
     * @throws IOException if the bus fails
     */
    protected void initExtra() throws IOException {}

    @PackageScope static void checkRotation(int rotation) {
        if (rotation < 0 || rotation > 3) throw new IllegalArgumentException("rotation must be 0..3")
    }

    @PackageScope void command(int cmd, int... params) throws IOException {
        byte[] data = new byte[params.length]
        for (int i = 0; i < params.length; i++) data[i] = (byte) params[i]
        connection.sendCommand(cmd, data)
    }

    /** Send a command with 16-bit big-endian parameters. */
    @PackageScope void command16(int cmd, int... values) throws IOException {
        byte[] data = new byte[values.length * 2]
        for (int i = 0; i < values.length; i++) {
            data[2 * i] = (byte) (values[i] >> 8)
            data[2 * i + 1] = (byte) values[i]
        }
        connection.sendCommand(cmd, data)
    }

    @PackageScope void applyRotation(int newRotation) {
        int restX = config.ramWidth - panelWidth - xOffset
        int restY = config.ramHeight - panelHeight - yOffset
        boolean swapped = (newRotation & 1) != 0
        rotation = newRotation
        width = swapped ? panelHeight : panelWidth
        height = swapped ? panelWidth : panelHeight
        col = ([xOffset, yOffset, restX, restY] as int[])[newRotation]
        row = ([yOffset, restX, restY, xOffset] as int[])[newRotation]
    }

    @PackageScope void sendMadctl() throws IOException {
        command(CMD_MADCTL, (ROTATION_BITS[rotation] ^ (mirrorX ? 0x40 : 0)) | (bgr ? 0x08 : 0))
    }

    @PackageScope void setWindow(int x, int y, int w, int h) throws IOException {
        command16(CMD_CASET, x + col, x + col + w - 1)
        command16(CMD_RASET, y + row, y + row + h - 1)
    }

    /** Intersect a rectangle with the screen; {@code null} when nothing is left. */
    private int[] clip(int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) return null
        int x1 = (int) Math.min((long) x + w, width)
        int y1 = (int) Math.min((long) y + h, height)
        x = Math.max(x, 0)
        y = Math.max(y, 0)
        return x1 > x && y1 > y ? [x, y, x1 - x, y1 - y] as int[] : null
    }

    /** @return logical width at the current rotation */
    int width() { return width; }

    /** @return logical height at the current rotation */
    int height() { return height; }

    /**
     * Fill the whole screen with one colour.
     *
     * @param color RGB565 colour
     * @throws IOException if the bus fails
     */
    void fill(int color) throws IOException {
        fillRect(0, 0, width, height, color)
    }

    /**
     * Fill a rectangle, clipped to the screen; nothing is sent if it is off screen.
     *
     * @param x     left column
     * @param y     top row
     * @param w     width in pixels
     * @param h     height in pixels
     * @param color RGB565 colour
     * @throws IOException if the bus fails
     */
    void fillRect(int x, int y, int w, int h, int color) throws IOException {
        int[] c = clip(x, y, w, h)
        if (c == null) return
        setWindow(c[0], c[1], c[2], c[3])
        connection.beginWrite(CMD_RAMWR)
        try {
            connection.sendFill(color, c[2] * c[3], config.format)
        } finally {
            connection.endWrite()
        }
    }

    /**
     * Set one pixel; ignored outside the screen.
     *
     * @param x     column
     * @param y     row
     * @param color RGB565 colour
     * @throws IOException if the bus fails
     */
    void drawPixel(int x, int y, int color) throws IOException {
        fillRect(x, y, 1, 1, color)
    }

    private static interface Source {
        void send(int from, int count) throws IOException
    }

    /**
     * Copy a bitmap of big-endian RGB565 bytes to the screen, clipped to the screen.
     *
     * @param x    left column
     * @param y    top row
     * @param w    bitmap width
     * @param h    bitmap height
     * @param data at least {@code w * h * 2} bytes
     * @throws IOException              if the bus fails
     * @throws IllegalArgumentException if {@code data} is too short
     */
    void blit(int x, int y, int w, int h, byte[] data) throws IOException {
        copyBitmap(x, y, w, h, data.length.intdiv(2),
                { int from, int count -> connection.sendPixels(data, 2 * from, 2 * count, config.format) })
    }

    /**
     * Copy a bitmap of 16-bit RGB565 values to the screen, clipped to the screen.
     *
     * @param x      left column
     * @param y      top row
     * @param w      bitmap width
     * @param h      bitmap height
     * @param pixels at least {@code w * h} values
     * @throws IOException              if the bus fails
     * @throws IllegalArgumentException if {@code pixels} is too short
     */
    void blit(int x, int y, int w, int h, short[] pixels) throws IOException {
        copyBitmap(x, y, w, h, pixels.length,
                { int from, int count -> connection.sendPixels(pixels, from, count, config.format) })
    }

    private void copyBitmap(int x, int y, int w, int h, int pixels, Source source) throws IOException {
        if (w <= 0 || h <= 0) return
        if (pixels < (long) w * h) throw new IllegalArgumentException("bitmap data is too short")
        int[] c = clip(x, y, w, h)
        if (c == null) return
        setWindow(c[0], c[1], c[2], c[3])
        int skipX = c[0] - x
        int skipY = c[1] - y
        connection.beginWrite(CMD_RAMWR)
        try {
            if (c[2] == w) {
                source.send(skipY * w, c[2] * c[3])
            } else {
                for (int r = skipY; r < skipY + c[3]; r++) source.send(r * w + skipX, c[2])
            }
        } finally {
            connection.endWrite()
        }
    }

    /**
     * Switch the display on (DISPON).
     *
     * @throws IOException if the bus fails
     */
    void displayOn() throws IOException { command(CMD_DISPON); }

    /**
     * Blank the display (DISPOFF); the RAM content is kept.
     *
     * @throws IOException if the bus fails
     */
    void displayOff() throws IOException { command(CMD_DISPOFF); }

    /**
     * Switch the module backlight (no effect without a BL pin on the connection).
     *
     * @param on backlight level
     * @throws IOException if the pin cannot be driven
     */
    void setBacklight(boolean on) throws IOException { connection.setBacklight(on); }
}
