package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;

import java.io.IOException;

/**
 * SH1107 over 4-wire SPI — minimal driver.
 *
 * <p>Same framebuffer, drawing and initialisation as {@link SH1107Minimal}, driven through a display connection
 * (CS, D/C = A0, RES optional, no BUSY). The chip must be strapped for 4-wire SPI (IM0 = IM1 = IM2 = 0), SPI mode 0,
 * up to 2 MHz. Every command byte, including arguments, is sent with D/C low; RAM data with D/C high. SPI cannot
 * read: {@code readStatus()} / {@code readPage()} of {@link SH1107SpiFull} throw {@link UnsupportedOperationException}.
 */
public class SH1107SpiMinimal extends SH1107Minimal {

    /**
     * Construct the driver and run the initialisation sequence (about 150 ms).
     *
     * @param connection   display connection
     * @param width        visible columns, 1..128
     * @param height       rows, a multiple of 8, 8..128
     * @param internalDcdc true for the internal charge pump
     * @throws IllegalArgumentException if an argument is out of range
     * @throws IOException              if a transfer fails
     */
    public SH1107SpiMinimal(DisplayConn connection, int width, int height, boolean internalDcdc)
            throws IOException {
        super(new MonoOledSpiBus(connection, 128), width, height, internalDcdc);
    }

    /** Construct with the defaults 128 x 128 and the internal DC-DC. */
    public SH1107SpiMinimal(DisplayConn connection) throws IOException {
        this(connection, 128, HEIGHT, true);
    }
}
