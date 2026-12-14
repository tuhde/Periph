package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import it.uhde.periph.connection.PixelFormat;
import java.io.IOException;

/**
 * ILI9488 colour TFT controller (320 x 480, 4-wire SPI) — minimal driver.
 *
 * <p>Drawing goes straight to display RAM, there is no framebuffer. Over SPI the chip only takes 18-bit pixels: the API
 * stays RGB565 and the display connection converts to three bytes per pixel. The
 * connection is a {@link DisplayConn} with no BUSY pin. See
 * {@code specs/display/ili9488.md}.
 */
public class Ili9488Minimal extends MipiTftMinimal {

    /** Panel columns in rotation 0. */
    public static final int WIDTH = 320;
    /** Panel rows in rotation 0. */
    public static final int HEIGHT = 480;

    // SLPOUT may not follow SLPIN sooner than 120 ms.
    private static final Config CONFIG =
            new Config(WIDTH, HEIGHT, PixelFormat.RGB666, 0x66, 120, 120, 120, 120);

    /**
     * Construct the driver for a common module: portrait, mirrored, BGR, not inverted.
     *
     * @param connection display connection (no BUSY pin)
     * @throws IOException if the bus fails
     */
    public Ili9488Minimal(DisplayConn connection) throws IOException {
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
    public Ili9488Minimal(DisplayConn connection, int rotation, boolean mirrorX, boolean invert,
                          boolean bgr) throws IOException {
        super(connection, CONFIG, WIDTH, HEIGHT, 0, 0, rotation, invert, bgr, mirrorX);
    }

    @Override
    void initExtra() throws IOException {
        // Panel, power and gamma values, in the order of the spec.
        command(0xE0, 0x00, 0x03, 0x09, 0x08, 0x16, 0x0A, 0x3F, 0x78, 0x4C, 0x09, 0x0A, 0x08, 0x16, 0x1A, 0x0F); // PGAMCTRL
        command(0xE1, 0x00, 0x16, 0x19, 0x03, 0x0F, 0x05, 0x32, 0x45, 0x46, 0x04, 0x0E, 0x0D, 0x35, 0x37, 0x0F); // NGAMCTRL
        command(0xC0, 0x17, 0x15); // PWCTRL1
        command(0xC1, 0x41); // PWCTRL2
        command(0xC5, 0x00, 0x12, 0x80); // VMCTRL
        command(0xB0, 0x00); // IFMODE
        command(0xB1, 0xA0); // FRMCTR1
        command(0xB4, 0x02); // INVTR
        command(0xB6, 0x02, 0x02, 0x3B); // DISCTRL
        command(0xB7, 0xC6); // ETMOD
        command(0xF7, 0xA9, 0x51, 0x2C, 0x82); // adjust control 3
    }
}
