package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;

import java.io.IOException;

/**
 * SSD1305 over 4-wire SPI — minimal driver.
 *
 * <p>Same framebuffer, drawing and initialisation as {@link SSD1305Minimal}, driven through a display connection
 * (CS, D/C, RES optional, no BUSY). The chip must be strapped for 4-wire SPI (BS0 = BS1 = BS2 = 0), SPI mode 0,
 * up to 4 MHz (2 MHz recommended). Every command byte, including arguments, is sent with D/C low; RAM data with D/C high. SPI cannot
 * read: {@code readStatus()} / {@code readPage()} of {@link SSD1305SpiFull} throw {@link UnsupportedOperationException}.
 */
public class SSD1305SpiMinimal extends SSD1305Minimal {

    /**
     * Construct the driver and run the initialisation sequence (about 100 ms).
     *
     * @param connection   display connection
     * @param width        visible columns, 1..132
     * @param height       rows, a multiple of 8, 16..64
     * @param columnOffset first RAM column shown (4 for 128-pixel modules)
     * @throws IllegalArgumentException if an argument is out of range
     * @throws IOException              if a transfer fails
     */
    public SSD1305SpiMinimal(DisplayConn connection, int width, int height, int columnOffset)
            throws IOException {
        super(new MonoOledSpiBus(connection, 132), width, height, columnOffset);
    }

    /** Construct with the defaults 128 x 64, column offset 4. */
    public SSD1305SpiMinimal(DisplayConn connection) throws IOException {
        this(connection, 128, HEIGHT, 4);
    }
}
