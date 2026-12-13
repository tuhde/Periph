package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import it.uhde.periph.connection.PixelFormat
import groovy.transform.CompileStatic
import java.io.IOException

/**
 * ST7789 colour TFT controller (up to 240 x 320, 4-wire SPI) — minimal driver.
 *
 * <p>Drawing goes straight to display RAM, there is no framebuffer. The
 * connection is a {@link DisplayConn} with no BUSY pin. See
 * {@code specs/display/st7789.md}.
 */
@CompileStatic
class St7789Minimal extends MipiTftMinimal {

    /** Controller RAM columns, and the default panel width. */
    static final int WIDTH = 240
    /** Controller RAM rows, and the default panel height. */
    static final int HEIGHT = 320

    private static final Config CONFIG = new Config(ramWidth: WIDTH, ramHeight: HEIGHT, format: PixelFormat.RGB565,
            colmod: 0x55, resetWaitMs: 120, swresetWaitMs: 120, slpoutWaitMs: 120, slpinWaitMs: 5)

    /**
     * Construct the driver for a 240 x 320 IPS panel.
     *
     * @param connection display connection (no BUSY pin)
     * @throws IOException if the bus fails
     */
    St7789Minimal(DisplayConn connection) throws IOException {
        this(connection, WIDTH, HEIGHT)
    }

    /**
     * Construct the driver for a centred IPS panel in rotation 0.
     *
     * @param connection display connection (no BUSY pin)
     * @param width      panel columns
     * @param height     panel rows
     * @throws IOException              if the bus fails
     * @throws IllegalArgumentException if the panel does not fit into 240 x 320
     */
    St7789Minimal(DisplayConn connection, int width, int height) throws IOException {
        this(connection, width, height, -1, -1, 0, true, false)
    }

    /**
     * Construct the driver and run the initialisation sequence.
     *
     * @param connection display connection (no BUSY pin)
     * @param width      panel columns in rotation 0
     * @param height     panel rows in rotation 0
     * @param xOffset    RAM column of the first visible pixel; -1 centres the panel
     * @param yOffset    RAM row of the first visible pixel; -1 centres the panel (0 for 240 x 240)
     * @param rotation   0..3 clockwise quarter turns
     * @param invert     display inversion (true for the common IPS modules)
     * @param bgr        panel colour filter is blue-green-red
     * @throws IOException              if the bus fails
     * @throws IllegalArgumentException if the panel does not fit into 240 x 320 or rotation is not 0..3
     */
    St7789Minimal(DisplayConn connection, int width, int height, int xOffset, int yOffset,
                         int rotation, boolean invert, boolean bgr) throws IOException {
        super(connection, CONFIG, width, height,
                xOffset == -1 ? (WIDTH - width).intdiv(2) : xOffset,
                yOffset == -1 ? (width == 240 && height == 240 ? 0 : (HEIGHT - height).intdiv(2)) : yOffset,
                rotation, invert, bgr)
    }
}
