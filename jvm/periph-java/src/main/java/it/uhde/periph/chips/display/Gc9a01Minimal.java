package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import it.uhde.periph.connection.PixelFormat;
import java.io.IOException;

/**
 * GC9A01 colour TFT controller (240 x 240 round panel, 4-wire SPI) — minimal driver.
 *
 * <p>Drawing goes straight to display RAM, there is no framebuffer. The
 * connection is a {@link DisplayConn} with no BUSY pin. See
 * {@code specs/display/gc9a01.md}.
 */
public class Gc9a01Minimal extends MipiTftMinimal {

    /** Panel columns in rotation 0. */
    public static final int WIDTH = 240;
    /** Panel rows in rotation 0. */
    public static final int HEIGHT = 240;

    // SLPOUT may not follow SLPIN sooner than 120 ms.
    private static final Config CONFIG =
            new Config(WIDTH, HEIGHT, PixelFormat.RGB565, 0x55, 120, 150, 120, 120);

    /**
     * Construct the driver for a common module: mirrored, BGR, inverted (IPS).
     *
     * @param connection display connection (no BUSY pin)
     * @throws IOException if the bus fails
     */
    public Gc9a01Minimal(DisplayConn connection) throws IOException {
        this(connection, 0, true, true, true);
    }

    /**
     * Construct the driver and run the initialisation sequence.
     *
     * @param connection display connection (no BUSY pin)
     * @param rotation   0..3 clockwise quarter turns
     * @param mirrorX    flip the column direction (true for the common modules)
     * @param invert     display inversion (true for this IPS panel)
     * @param bgr        panel colour filter is blue-green-red
     * @throws IOException              if the bus fails
     * @throws IllegalArgumentException if rotation is not 0..3
     */
    public Gc9a01Minimal(DisplayConn connection, int rotation, boolean mirrorX, boolean invert,
                          boolean bgr) throws IOException {
        super(connection, CONFIG, WIDTH, HEIGHT, 0, 0, rotation, invert, bgr, mirrorX);
    }

    @Override
    void initExtra() throws IOException {
        // Inter-register enable, power, timing and gamma values, in the order of the spec.
        // Most registers are undocumented (from Adafruit_GC9A01A).
        command(0xEF);
        command(0xEB, 0x14);
        command(0xFE);
        command(0xEF);
        command(0xEB, 0x14);
        command(0x84, 0x40);
        command(0x85, 0xFF);
        command(0x86, 0xFF);
        command(0x87, 0xFF);
        command(0x88, 0x0A);
        command(0x89, 0x21);
        command(0x8A, 0x00);
        command(0x8B, 0x80);
        command(0x8C, 0x01);
        command(0x8D, 0x01);
        command(0x8E, 0xFF);
        command(0x8F, 0xFF);
        command(0xB6, 0x00, 0x00);
        command(0x90, 0x08, 0x08, 0x08, 0x08);
        command(0xBD, 0x06);
        command(0xBC, 0x00);
        command(0xFF, 0x60, 0x01, 0x04);
        command(0xC3, 0x13);
        command(0xC4, 0x13);
        command(0xC9, 0x22);
        command(0xBE, 0x11);
        command(0xE1, 0x10, 0x0E);
        command(0xDF, 0x21, 0x0C, 0x02);
        command(0xF0, 0x45, 0x09, 0x08, 0x08, 0x26, 0x2A);
        command(0xF1, 0x43, 0x70, 0x72, 0x36, 0x37, 0x6F);
        command(0xF2, 0x45, 0x09, 0x08, 0x08, 0x26, 0x2A);
        command(0xF3, 0x43, 0x70, 0x72, 0x36, 0x37, 0x6F);
        command(0xED, 0x1B, 0x0B);
        command(0xAE, 0x77);
        command(0xCD, 0x63);
        command(0xE8, 0x34);
        command(0x62, 0x18, 0x0D, 0x71, 0xED, 0x70, 0x70, 0x18, 0x0F, 0x71, 0xEF, 0x70, 0x70);
        command(0x63, 0x18, 0x11, 0x71, 0xF1, 0x70, 0x70, 0x18, 0x13, 0x71, 0xF3, 0x70, 0x70);
        command(0x64, 0x28, 0x29, 0xF1, 0x01, 0xF1, 0x00, 0x07);
        command(0x66, 0x3C, 0x00, 0xCD, 0x67, 0x45, 0x45, 0x10, 0x00, 0x00, 0x00);
        command(0x67, 0x00, 0x3C, 0x00, 0x00, 0x00, 0x01, 0x54, 0x10, 0x32, 0x98);
        command(0x74, 0x10, 0x85, 0x80, 0x00, 0x00, 0x4E, 0x00);
        command(0x98, 0x3E, 0x07);
    }
}
