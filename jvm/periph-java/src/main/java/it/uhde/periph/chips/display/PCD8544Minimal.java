package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;

import java.io.IOException;

/**
 * PCD8544 48 x 84 monochrome LCD controller-driver (Nokia 3310 / 5110 displays) — minimal driver (4-wire SPI).
 *
 * <p>SPI mode 0, at most 4 MHz, through a display connection (CS = SCE, D/C, RES). The chip cannot be read, so
 * initialisation cannot detect a missing display.
 *
 * <p>All drawing goes into a 504-byte framebuffer (6 banks of 84 columns, bit 0 = top pixel of the bank);
 * {@link #show()} sends it to the display RAM. A blank screen usually means that the contrast (LCD voltage VOP) is
 * too low, a solid black one that it is too high; adjust the contrast first, then the bias.
 * {@code VLCD = 3.06 V + VOP * 0.06 V}.
 */
public class PCD8544Minimal {

    public static final int WIDTH = 84;
    public static final int HEIGHT = 48;
    /** Number of 8-pixel banks. */
    public static final int PAGES = 6;

    protected static final int CMD_FUNCTION = 0x20;     // | PD << 2 | V << 1 | H
    protected static final int CMD_EXTENDED = 0x21;     // function set with H = 1
    protected static final int CMD_POWER_DOWN = 0x24;   // function set with PD = 1
    protected static final int CMD_BLANK = 0x08;
    protected static final int CMD_ALL_ON = 0x09;
    protected static final int CMD_NORMAL = 0x0C;
    protected static final int CMD_INVERSE = 0x0D;
    protected static final int CMD_TEMP = 0x04;         // | TC (H = 1)
    protected static final int CMD_BIAS = 0x10;         // | BS (H = 1)
    protected static final int CMD_VOP = 0x80;          // | VOP (H = 1)
    protected static final int CMD_Y = 0x40;            // | bank (H = 0)
    protected static final int CMD_X = 0x80;            // | column (H = 0)

    protected final MonoOledBus bus;
    protected final MonoFramebuffer canvas = new MonoFramebuffer(WIDTH, HEIGHT);
    protected int contrast;
    protected int bias;
    protected int tempCoefficient;
    protected boolean displayOn = true;
    protected boolean invert;
    protected boolean allOn;

    /**
     * Construct the driver and initialise the panel.
     *
     * @param connection      display connection (CS, D/C, RES)
     * @param contrast        LCD voltage VOP, 0..90 (60 is about 6.7 V, common module practice)
     * @param bias            bias system BS, 0..7
     * @param tempCoefficient VLCD temperature coefficient, 0..3
     * @throws IllegalArgumentException if a setting is out of range
     * @throws IOException              if a transfer fails
     */
    public PCD8544Minimal(DisplayConn connection, int contrast, int bias, int tempCoefficient) throws IOException {
        this.contrast = check(contrast, 90, "contrast");
        this.bias = check(bias, 7, "bias");
        this.tempCoefficient = check(tempCoefficient, 3, "tempCoefficient");
        this.bus = new MonoOledSpiBus(connection, WIDTH);
        bus.hardwareReset();
        sendSettings();
        writeBlank();
        command(CMD_NORMAL);
    }

    /** Construct with the defaults: contrast 60, bias 3, temperature coefficient 0. */
    public PCD8544Minimal(DisplayConn connection) throws IOException {
        this(connection, 60, 3, 0);
    }

    /** Zero the framebuffer. Call {@link #show()} to update the panel. */
    public void clear() {
        canvas.clear();
    }

    /**
     * Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *
     * @param x  column, 0..83
     * @param y  row, 0..47
     * @param on true to set the pixel, false to clear it
     */
    public void setPixel(int x, int y, boolean on) {
        canvas.setPixel(x, y, on);
    }

    /** Set one pixel. */
    public void setPixel(int x, int y) {
        canvas.setPixel(x, y, true);
    }

    /**
     * Write the whole framebuffer to the display RAM (address 0, 0, then 504 data bytes).
     *
     * @throws IOException if a transfer fails
     */
    public void show() throws IOException {
        setAddress(0);
        bus.writeData(canvas.data(), 0, WIDTH * PAGES);
    }

    // ---- internals -----------------------------------------------------------------------

    protected static int check(int value, int max, String name) {
        if (value < 0 || value > max) throw new IllegalArgumentException(name + " must be 0.." + max);
        return value;
    }

    protected void command(int... values) throws IOException {
        byte[] b = new byte[values.length];
        for (int i = 0; i < values.length; i++) b[i] = (byte) values[i];
        bus.writeCommands(b);
    }

    protected void sendSettings() throws IOException {
        command(CMD_EXTENDED, CMD_TEMP | tempCoefficient, CMD_BIAS | bias, CMD_VOP | contrast, CMD_FUNCTION);
    }

    protected void setAddress(int page) throws IOException {
        command(CMD_Y | page, CMD_X);
    }

    protected void writeBlank() throws IOException {
        setAddress(0);
        bus.writeData(new byte[WIDTH * PAGES], 0, WIDTH * PAGES);
    }

    /** Display control byte of the cached state: blank wins over all-on, which wins over inverse. */
    protected int mode() {
        if (!displayOn) return CMD_BLANK;
        if (allOn) return CMD_ALL_ON;
        return invert ? CMD_INVERSE : CMD_NORMAL;
    }
}
