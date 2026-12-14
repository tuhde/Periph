package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import groovy.transform.PackageScope

/**
 * Framebuffer, settings cache, column mapping and initialisation of the ST7565 command set family.
 *
 * <p>Not used directly: it is the base of {@link ST7565Minimal}, {@link UC1701Minimal} and {@link NT7534Minimal}.
 * The methods the Full drivers share are in {@link ST756xFullOps}.
 */
@CompileStatic
abstract class ST756xCore {

    static final int WIDTH = 132
    static final int HEIGHT = 64
    /** RAM page of the icon line. */
    static final int ICON_PAGE = 8

    @PackageScope static final int CMD_COL_LO = 0x00 // | column[3:0]
    @PackageScope static final int CMD_COL_HI = 0x10 // | column[7:4]
    @PackageScope static final int CMD_RATIO = 0x20 // | RR
    @PackageScope static final int CMD_POWER = 0x28 // | booster << 2 | regulator << 1 | follower
    @PackageScope static final int CMD_START_LINE = 0x40 // | line
    @PackageScope static final int CMD_VOLUME = 0x81 // + EV
    @PackageScope static final int CMD_SEG = 0xA0 // | reversed
    @PackageScope static final int CMD_BIAS = 0xA2 // | (1 for 1/7)
    @PackageScope static final int CMD_ALL_ON = 0xA4 // | on
    @PackageScope static final int CMD_INVERT = 0xA6 // | on
    @PackageScope static final int CMD_DISPLAY = 0xAE // | on
    @PackageScope static final int CMD_PAGE = 0xB0 // | page
    @PackageScope static final int CMD_COM = 0xC0 // | (reversed << 3)
    @PackageScope static final int CMD_RESET = 0xE2
    @PackageScope static final int CMD_BOOSTER = 0xF8 // + level (ST7565 / ST7567)
    @PackageScope static final int CMD_APC0 = 0xFA // + TC << 7 | 0x10 | WA (UC1701 only)

    @PackageScope final MonoOledBus bus
    @PackageScope final ST756xVariant variant
    @PackageScope final int width
    @PackageScope final int height
    @PackageScope final int pages
    @PackageScope final int offset
    @PackageScope final boolean segReverse
    @PackageScope final boolean comReverse
    @PackageScope final MonoFramebuffer canvas
    @PackageScope int biasValue
    @PackageScope int rr
    @PackageScope int volume
    @PackageScope int boosterBits
    @PackageScope boolean mx
    @PackageScope boolean my
    @PackageScope int scrollLine
    @PackageScope boolean inverted
    @PackageScope boolean allPixelsOn
    @PackageScope boolean displayOn
    @PackageScope boolean sleeping
    @PackageScope int power = 0x07
    @PackageScope int nLineCount
    @PackageScope boolean highPowerMode
    @PackageScope int apc0 = 0x90

    /**
     * Validate the settings and run the initialisation sequence.
     *
     * @param ratioCode regulation ratio code 0..7
     * @param booster   booster command argument (unused on the UC1701 and NT7534)
     */
    @PackageScope
    ST756xCore(MonoOledBus bus, ST756xVariant variant, int width, int height, int columnOffset, int bias, int ratioCode,
               int contrast, int booster, boolean segReverse, boolean comReverse) throws IOException {
        if (width < 1 || width > WIDTH) throw new IllegalArgumentException("width must be 1..132")
        if (height < 8 || height > HEIGHT || height % 8 != 0) {
            throw new IllegalArgumentException("height must be a multiple of 8, 8..64")
        }
        if (columnOffset < 0 || columnOffset + width > WIDTH) {
            throw new IllegalArgumentException("columnOffset + width must be at most 132")
        }
        checkBias(bias)
        checkContrast(contrast)
        if (ratioCode < 0 || ratioCode > 7) throw new IllegalArgumentException("resistorRatio must be 0..7")
        this.bus = bus
        this.variant = variant
        if (!driveOk(ratioCode, contrast)) {
            throw new IllegalArgumentException("contrast exceeds the VLCD limit of this resistor ratio")
        }
        this.width = width
        this.height = height
        this.pages = height.intdiv(8)
        this.offset = columnOffset
        this.biasValue = bias
        this.rr = ratioCode
        this.volume = contrast
        this.boosterBits = booster
        this.segReverse = segReverse
        this.comReverse = comReverse
        this.mx = segReverse
        this.my = comReverse
        this.canvas = new MonoFramebuffer(width, height)
        initSequence()
    }

    /** @return the visible columns of the framebuffer */
    int width() {
        return width
    }

    /** @return the rows of the framebuffer */
    int height() {
        return height
    }

    /** Zero the framebuffer. Call {@link #show()} to update the panel. */
    void clear() {
        canvas.clear()
    }

    /**
     * Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *
     * @param x  column, 0 .. width - 1
     * @param y  row, 0 .. height - 1
     * @param on true to set the pixel, false to clear it
     */
    void setPixel(int x, int y, boolean on) {
        canvas.setPixel(x, y, on)
    }

    /** Set one pixel in the framebuffer. */
    void setPixel(int x, int y) {
        setPixel(x, y, true)
    }

    /**
     * Write the whole framebuffer to the display RAM (page + column command, then {@code width} data bytes per page).
     *
     * @throws IOException if a transfer fails
     */
    void show() throws IOException {
        for (int page = 0; page < pages; page++) showPage0(page)
    }

    // ---- internals ------------------------------------------------------------------------

    @PackageScope static void checkBias(int bias) {
        if (bias != 7 && bias != 9) throw new IllegalArgumentException("bias must be 7 or 9")
    }

    @PackageScope static void checkContrast(int value) {
        if (value < 0 || value > 63) throw new IllegalArgumentException("contrast must be 0..63")
    }

    @PackageScope static void sleepMs(long ms) throws IOException {
        try {
            Thread.sleep(ms)
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
            throw new IOException("interrupted", e)
        }
    }

    @PackageScope void command(int... values) throws IOException {
        byte[] b = new byte[values.length]
        for (int i = 0; i < values.length; i++) b[i] = (byte) values[i]
        bus.writeCommands(b)
    }

    @PackageScope int ramColumn() {
        return mx ? WIDTH - width - offset : offset
    }

    @PackageScope void writePage(int page, int column, byte[] data, int off, int len) throws IOException {
        command(CMD_PAGE | page, CMD_COL_HI | (column >> 4), CMD_COL_LO | (column & 0x0F))
        bus.writeData(data, off, len)
    }

    @PackageScope void showPage0(int page) throws IOException {
        writePage(page, ramColumn(), canvas.data(), page * width, width)
    }

    /** False if the ratio / contrast combination exceeds the UC1701 VLCD limit. */
    @PackageScope boolean driveOk(int ratioCode, int value) {
        if (variant != ST756xVariant.UC1701) return true
        if (ratioCode == 5) return value <= 62
        if (ratioCode == 6) return value <= 48
        if (ratioCode == 7) return value <= 37
        return true
    }

    /** Cache and send ratio code 0..7; rejected if the contrast exceeds the VLCD limit of the ratio. */
    @PackageScope void applyRatioCode(int ratioCode) throws IOException {
        if (ratioCode < 0 || ratioCode > 7) throw new IllegalArgumentException("resistorRatio must be 0..7")
        if (!driveOk(ratioCode, volume)) {
            throw new IllegalArgumentException("contrast exceeds the VLCD limit of this resistor ratio")
        }
        rr = ratioCode
        command(CMD_RATIO | ratioCode)
    }

    /** The cached settings as one command stream, without display on/off and power control. */
    @PackageScope int[] settings() {
        List<Integer> out = [
                CMD_BIAS | (biasValue == 7 ? 1 : 0),
                CMD_SEG | (mx ? 1 : 0),
                CMD_COM | (my ? 8 : 0),
                CMD_START_LINE | scrollLine,
                CMD_INVERT | (inverted ? 1 : 0),
                CMD_ALL_ON | (allPixelsOn || sleeping ? 1 : 0)]
        if (variant == ST756xVariant.ST7565 || variant == ST756xVariant.ST7567) {
            out.addAll([CMD_BOOSTER, boosterBits])
        }
        out.addAll([CMD_RATIO | rr, CMD_VOLUME, volume])
        if (variant == ST756xVariant.UC1701) out.addAll([CMD_APC0, apc0])
        return out as int[]
    }

    /** Reset, setup stream, power circuits, 100 ms, RAM clear, display on. */
    private void initSequence() throws IOException {
        if (bus.canRead()) {
            command(CMD_RESET) // I2C: no reset line
        } else {
            bus.hardwareReset()
            sleepMs(variant == ST756xVariant.UC1701 ? 120 : 1)
        }
        int[] settings = settings()
        int[] setup = new int[settings.length + 1]
        setup[0] = CMD_DISPLAY
        System.arraycopy(settings, 0, setup, 1, settings.length)
        command(setup)
        command(CMD_POWER | 0x04, CMD_POWER | 0x06, CMD_POWER | 0x07)
        sleepMs(100)
        byte[] blank = new byte[WIDTH]
        for (int page = 0; page <= ICON_PAGE; page++) writePage(page, 0, blank, 0, WIDTH)
        displayOn = true
        command(CMD_DISPLAY | 1)
    }
}
