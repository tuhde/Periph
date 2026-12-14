package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import it.uhde.periph.connection.PixelFormat;
import java.io.IOException;

/**
 * ILI9341 colour TFT controller (240 x 320, 4-wire SPI) — minimal driver.
 *
 * <p>Drawing goes straight to display RAM, there is no framebuffer. The
 * connection is a {@link DisplayConn} with no BUSY pin. See
 * {@code specs/display/ili9341.md}.
 */
public class Ili9341Minimal extends MipiTftMinimal {

    /** Panel columns in rotation 0. */
    public static final int WIDTH = 240;
    /** Panel rows in rotation 0. */
    public static final int HEIGHT = 320;

    // SLPOUT may not follow SLPIN sooner than 120 ms.
    private static final Config CONFIG =
            new Config(WIDTH, HEIGHT, PixelFormat.RGB565, 0x55, 120, 120, 120, 120);

    /**
     * Construct the driver for a common module: portrait, mirrored, BGR, not inverted.
     *
     * @param connection display connection (no BUSY pin)
     * @throws IOException if the bus fails
     */
    public Ili9341Minimal(DisplayConn connection) throws IOException {
        this(connection, 0, true, false, true);
    }

    /**
     * Construct the driver and run the initialisation sequence.
     *
     * @param connection display connection (no BUSY pin)
     * @param rotation   0..3 clockwise quarter turns
     * @param mirrorX    flip the column direction (true for the common modules)
     * @param invert     display inversion (true for IPS modules)
     * @param bgr        panel colour filter is blue-green-red
     * @throws IOException              if the bus fails
     * @throws IllegalArgumentException if rotation is not 0..3
     */
    public Ili9341Minimal(DisplayConn connection, int rotation, boolean mirrorX, boolean invert,
                          boolean bgr) throws IOException {
        super(connection, CONFIG, WIDTH, HEIGHT, 0, 0, rotation, invert, bgr, mirrorX);
    }

    @Override
    void initExtra() throws IOException {
        // Power, timing, pump and gamma values, in the order of the spec.
        command(0xCF, 0x00, 0xC1, 0x30); // power control B
        command(0xED, 0x64, 0x03, 0x12, 0x81); // power-on sequence
        command(0xE8, 0x85, 0x00, 0x78); // driver timing A
        command(0xCB, 0x39, 0x2C, 0x00, 0x34, 0x02); // power control A
        command(0xF7, 0x20); // pump ratio
        command(0xEA, 0x00, 0x00); // driver timing B
        command(0xC0, 0x23); // PWCTR1
        command(0xC1, 0x10); // PWCTR2
        command(0xC5, 0x3E, 0x28); // VMCTR1
        command(0xC7, 0x86); // VMCTR2
        command(0xB1, 0x00, 0x18); // FRMCTR1
        command(0xB6, 0x08, 0x82, 0x27); // DFUNCTR
        command(0xF2, 0x00); // 3GAMMA off
        command(0x26, 0x01); // GAMSET
        command(0xE0, 0x0F, 0x31, 0x2B, 0x0C, 0x0E, 0x08, 0x4E, 0xF1, 0x37, 0x07, 0x10, 0x03, 0x0E, 0x09, 0x00); // PGAMCTRL
        command(0xE1, 0x00, 0x0E, 0x14, 0x03, 0x11, 0x07, 0x31, 0xC1, 0x48, 0x08, 0x0F, 0x0C, 0x31, 0x36, 0x0F); // NGAMCTRL
    }
}
