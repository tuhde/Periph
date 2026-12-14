package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;

import java.io.IOException;

/**
 * ST7565 132 x 65 monochrome dot-matrix LCD controller-driver — minimal driver (4-wire SPI).
 *
 * <p>Drives a monochrome LCD (typically 128 x 64, e.g. EA DOGM128 or Mini12864) over SPI mode 0, up to 4 MHz at
 * every supply voltage, through a display connection (CS, D/C = A0, RES = RSTB, no BUSY). The chip cannot be read,
 * so initialisation cannot detect a missing display.
 *
 * <p>All drawing goes into a framebuffer of {@code width * height / 8} bytes (page-major, bit 0 = top pixel of the
 * page); {@link #show()} sends it page by page. The LCD drive voltage is
 * {@code V0 = ratio * (99 + contrast) / 162 * 2.1 V}; a blank or solid black screen usually means that these two
 * values or the bias do not suit the panel.
 *
 * <p>The ST7567 is covered by {@link ST7567Minimal} (I2C) and {@link ST7567SpiMinimal} (SPI).
 */
public class ST7565Minimal {

    public static final int WIDTH = 132;
    public static final int HEIGHT = 64;
    /** RAM page of the icon line. */
    public static final int ICON_PAGE = 8;

    protected static final int CMD_COL_LO = 0x00;       // | column[3:0]
    protected static final int CMD_COL_HI = 0x10;       // | column[7:4]
    protected static final int CMD_RATIO = 0x20;        // | RR
    protected static final int CMD_POWER = 0x28;        // | booster << 2 | regulator << 1 | follower
    protected static final int CMD_START_LINE = 0x40;   // | line
    protected static final int CMD_VOLUME = 0x81;       // + EV
    protected static final int CMD_SEG = 0xA0;          // | reversed
    protected static final int CMD_BIAS = 0xA2;         // | (1 for 1/7)
    protected static final int CMD_ALL_ON = 0xA4;       // | on
    protected static final int CMD_INVERT = 0xA6;       // | on
    protected static final int CMD_DISPLAY = 0xAE;      // | on
    protected static final int CMD_PAGE = 0xB0;         // | page
    protected static final int CMD_COM = 0xC0;          // | (reversed << 3)
    protected static final int CMD_RESET = 0xE2;
    protected static final int CMD_BOOSTER = 0xF8;      // + level

    protected final MonoOledBus bus;
    protected final boolean st7567;
    protected final int width;
    protected final int height;
    protected final int pages;
    protected final int offset;
    protected final boolean segReverse;
    protected final boolean comReverse;
    protected final MonoFramebuffer canvas;
    protected int bias;
    protected int rr;
    protected int contrast;
    protected int booster;
    protected boolean mx;
    protected boolean my;
    protected int startLine;
    protected boolean invert;
    protected boolean allOn;
    protected boolean displayOn;
    protected boolean sleeping;
    protected int power = 0x07;
    protected int nLine;
    protected boolean highPower;

    /**
     * Construct the driver and initialise the panel (about 100 ms).
     *
     * @param connection      display connection (CS, D/C = A0, RES = RSTB)
     * @param width           visible columns, 1..132
     * @param height          rows, a multiple of 8, 8..64
     * @param columnOffset    first SEG output wired to the panel; columnOffset + width at most 132
     * @param bias            LCD bias, 7 (1/7) or 9 (1/9)
     * @param regulationRatio voltage regulator resistor ratio, 3.0..6.5 in steps of 0.5
     * @param contrast        electronic volume, 0..63
     * @param booster         booster level, 4, 5 or 6
     * @param segReverse      reverse the SEG direction
     * @param comReverse      reverse the COM direction
     * @throws IllegalArgumentException if a setting is out of range
     * @throws IOException              if a transfer fails
     */
    public ST7565Minimal(DisplayConn connection, int width, int height, int columnOffset, int bias, double regulationRatio,
                         int contrast, int booster, boolean segReverse, boolean comReverse)
            throws IOException {
        this(new MonoOledSpiBus(connection, WIDTH), false, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse);
    }

    /** Construct with the defaults 128 x 64, column offset 4, bias 9, ratio 6.5, contrast 22, booster 4, SEG normal, COM reversed. */
    public ST7565Minimal(DisplayConn connection) throws IOException {
        this(connection, 128, HEIGHT, 4, 9, 6.5, 22, 4, false, true);
    }

    /** Construct on an explicit transport. */
    protected ST7565Minimal(MonoOledBus bus, boolean st7567, int width, int height, int columnOffset, int bias, double regulationRatio,
                         int contrast, int booster, boolean segReverse, boolean comReverse) throws IOException {
        if (width < 1 || width > WIDTH) throw new IllegalArgumentException("width must be 1..132");
        if (height < 8 || height > HEIGHT || height % 8 != 0) {
            throw new IllegalArgumentException("height must be a multiple of 8, 8..64");
        }
        if (columnOffset < 0 || columnOffset + width > WIDTH) {
            throw new IllegalArgumentException("columnOffset + width must be at most 132");
        }
        checkBias(bias);
        checkContrast(contrast);
        this.bus = bus;
        this.st7567 = st7567;
        this.width = width;
        this.height = height;
        this.pages = height / 8;
        this.offset = columnOffset;
        this.bias = bias;
        this.rr = ratioCode(regulationRatio);
        this.contrast = contrast;
        this.booster = boosterCode(booster, st7567);
        this.segReverse = segReverse;
        this.comReverse = comReverse;
        this.mx = segReverse;
        this.my = comReverse;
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
     * Write the whole framebuffer to the display RAM (page + column command, then {@code width} data bytes per page).
     *
     * @throws IOException if a transfer fails
     */
    public void show() throws IOException {
        for (int page = 0; page < pages; page++) showPage0(page);
    }

    // ---- internals ------------------------------------------------------------------------

    protected static void checkBias(int bias) {
        if (bias != 7 && bias != 9) throw new IllegalArgumentException("bias must be 7 or 9");
    }

    protected static void checkContrast(int value) {
        if (value < 0 || value > 63) throw new IllegalArgumentException("contrast must be 0..63");
    }

    /** Convert a regulation ratio to RR. */
    protected static int ratioCode(double ratio) {
        double steps = (ratio - 3.0) * 2;
        if (!(ratio >= 3.0 && ratio <= 6.5) || Math.abs(steps - Math.rint(steps)) > 0.001) {
            throw new IllegalArgumentException("regulationRatio must be 3.0..6.5 in steps of 0.5");
        }
        return (int) Math.rint(steps);
    }

    protected static int boosterCode(int level, boolean st7567) {
        if (level == 4) return 0x00;
        if (level == 5) return 0x01;
        if (level == 6 && !st7567) return 0x03;
        throw new IllegalArgumentException(st7567 ? "booster must be 4 or 5" : "booster must be 4, 5 or 6");
    }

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

    protected int ramColumn() {
        return mx ? WIDTH - width - offset : offset;
    }

    protected void writePage(int page, int column, byte[] data, int off, int len) throws IOException {
        command(CMD_PAGE | page, CMD_COL_HI | (column >> 4), CMD_COL_LO | (column & 0x0F));
        bus.writeData(data, off, len);
    }

    protected void showPage0(int page) throws IOException {
        writePage(page, ramColumn(), canvas.data(), page * width, width);
    }

    /** The cached settings as one command stream, without display on/off and power control. */
    protected int[] settings() {
        return new int[] {
                CMD_BIAS | (bias == 7 ? 1 : 0),
                CMD_SEG | (mx ? 1 : 0),
                CMD_COM | (my ? 8 : 0),
                CMD_START_LINE | startLine,
                CMD_INVERT | (invert ? 1 : 0),
                CMD_ALL_ON | (allOn || sleeping ? 1 : 0),
                CMD_BOOSTER, booster,
                CMD_RATIO | rr,
                CMD_VOLUME, contrast};
    }

    /** Reset, setup stream, power circuits, 100 ms, RAM clear, display on. */
    private void initSequence() throws IOException {
        if (bus.canRead()) {
            command(CMD_RESET);             // I2C: no reset line
        } else {
            bus.hardwareReset();
            sleepMs(1);
        }
        int[] settings = settings();
        int[] setup = new int[settings.length + 1];
        setup[0] = CMD_DISPLAY;
        System.arraycopy(settings, 0, setup, 1, settings.length);
        command(setup);
        command(CMD_POWER | 0x04, CMD_POWER | 0x06, CMD_POWER | 0x07);
        sleepMs(100);
        byte[] blank = new byte[WIDTH];
        for (int page = 0; page <= ICON_PAGE; page++) writePage(page, 0, blank, 0, WIDTH);
        displayOn = true;
        command(CMD_DISPLAY | 1);
    }
}
