package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import it.uhde.periph.connection.PixelFormat;
import java.io.IOException;

/**
 * ST7735 colour TFT controller (up to 132 x 162, 4-wire SPI) — minimal driver.
 *
 * <p>Drawing goes straight to display RAM, there is no framebuffer. The
 * connection is a {@link DisplayConn} with no BUSY pin. See
 * {@code specs/display/st7735.md}.
 */
public class St7735Minimal extends MipiTftMinimal {

    /** Panel preset of a module: size, controller RAM, offsets, colour order, inversion. */
    public enum Panel {
        /** 1.8" green tab (default). */
        GREEN_128X160(128, 160, 132, 162, 2, 1, true, false),
        /** 1.8" red tab. */
        RED_128X160(128, 160, 128, 160, 0, 0, true, false),
        /** 1.8" black tab. */
        BLACK_128X160(128, 160, 128, 160, 0, 0, false, false),
        /** 1.44" green tab. */
        GREEN_128X128(128, 128, 132, 132, 2, 1, true, false),
        /** older 0.96" module. */
        MINI_80X160(80, 160, 128, 160, 24, 0, false, false),
        /** 0.96" IPS module. */
        MINI_80X160_IPS(80, 160, 132, 162, 26, 1, true, true);

        final int width;
        final int height;
        final int ramWidth;
        final int ramHeight;
        final int xOffset;
        final int yOffset;
        final boolean bgr;
        final boolean invert;

        Panel(int width, int height, int ramWidth, int ramHeight, int xOffset, int yOffset,
              boolean bgr, boolean invert) {
            this.width = width;
            this.height = height;
            this.ramWidth = ramWidth;
            this.ramHeight = ramHeight;
            this.xOffset = xOffset;
            this.yOffset = yOffset;
            this.bgr = bgr;
            this.invert = invert;
        }

        Config config() {
            return new Config(ramWidth, ramHeight, PixelFormat.RGB565, 0x55, 120, 120, 120, 120);
        }

        int width(int custom) {
            return custom == 0 ? width : custom;
        }

        int height(int custom) {
            return custom == 0 ? height : custom;
        }

        /** Offset given by the caller, else the preset's, else centred for a custom size. */
        int xOffset(int given, int w, int h) {
            if (given != -1) return given;
            return width(w) == width && height(h) == height ? xOffset : (ramWidth - width(w)) / 2;
        }

        int yOffset(int given, int w, int h) {
            if (given != -1) return given;
            return width(w) == width && height(h) == height ? yOffset : (ramHeight - height(h)) / 2;
        }
    }

    /** Vendor initialisation: command followed by its parameters. */
    private static final int[][] INIT = {
            {0xB1, 0x01, 0x2C, 0x2D},
            {0xB2, 0x01, 0x2C, 0x2D},
            {0xB3, 0x01, 0x2C, 0x2D, 0x01, 0x2C, 0x2D},
            {0xB4, 0x07},
            {0xC0, 0xA2, 0x02, 0x84},
            {0xC1, 0xC5},
            {0xC2, 0x0A, 0x00},
            {0xC3, 0x8A, 0x2A},
            {0xC4, 0x8A, 0xEE},
            {0xC5, 0x0E},
            {0xE0, 0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D, 0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10},
            {0xE1, 0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D, 0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10},
    };

    /**
     * Construct the driver for a 1.8" green tab module.
     *
     * @param connection display connection (no BUSY pin)
     * @throws IOException if the bus fails
     */
    public St7735Minimal(DisplayConn connection) throws IOException {
        this(connection, Panel.GREEN_128X160);
    }

    /**
     * Construct the driver for a panel preset.
     *
     * @param connection display connection (no BUSY pin)
     * @param panel      panel preset
     * @throws IOException if the bus fails
     */
    public St7735Minimal(DisplayConn connection, Panel panel) throws IOException {
        this(connection, panel, 0);
    }

    /**
     * Construct the driver for a panel preset in a given orientation.
     *
     * @param connection display connection (no BUSY pin)
     * @param panel      panel preset
     * @param rotation   0..3 clockwise quarter turns
     * @throws IOException if the bus fails
     */
    public St7735Minimal(DisplayConn connection, Panel panel, int rotation) throws IOException {
        this(connection, panel, rotation, 0, 0, -1, -1, null, null);
    }

    /**
     * Construct the driver and run the initialisation sequence.
     *
     * @param connection display connection (no BUSY pin)
     * @param panel      panel preset
     * @param rotation   0..3 clockwise quarter turns
     * @param width      panel columns in rotation 0; 0 takes the preset's
     * @param height     panel rows in rotation 0; 0 takes the preset's
     * @param xOffset    RAM column of the first visible pixel; -1 takes the preset's, or centres a custom size
     * @param yOffset    RAM row of the first visible pixel; -1 as for {@code xOffset}
     * @param invert     display inversion; {@code null} takes the preset's
     * @param bgr        BGR colour filter; {@code null} takes the preset's
     * @throws IOException              if the bus fails
     * @throws IllegalArgumentException if the panel does not fit the controller RAM or rotation is not 0..3
     */
    public St7735Minimal(DisplayConn connection, Panel panel, int rotation, int width, int height,
                         int xOffset, int yOffset, Boolean invert, Boolean bgr) throws IOException {
        super(connection, panel.config(), panel.width(width), panel.height(height),
                panel.xOffset(xOffset, width, height), panel.yOffset(yOffset, width, height), rotation,
                invert == null ? panel.invert : invert, bgr == null ? panel.bgr : bgr);
    }

    @Override
    void initExtra() throws IOException {
        for (int[] step : INIT) {
            command(step[0], java.util.Arrays.copyOfRange(step, 1, step.length));
        }
    }
}
