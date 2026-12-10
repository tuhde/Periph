package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;

import java.io.IOException;

/**
 * SSD1327 over 4-wire SPI — minimal driver.
 *
 * <p>Same framebuffer and initialisation as {@link SSD1327Minimal}, driven through a display connection (CS, D/C,
 * RES optional, no BUSY). The chip must be strapped for 4-wire SPI (BS[2:0] = 000), SPI mode 0, up to 4 MHz. Every
 * command byte, including its parameters, is sent with D/C low; RAM data with D/C high.
 */
public class SSD1327SpiMinimal extends SSD1327Minimal {

    /**
     * Construct the driver and run the initialisation sequence (about 500 ms).
     *
     * @param connection display connection
     * @param width      visible columns, even, 2..128
     * @param height     rows, 16..128
     * @param remap      value for the {@code 0xA0} re-map command
     * @throws IllegalArgumentException if an argument is out of range
     * @throws IOException              if a transfer fails
     */
    public SSD1327SpiMinimal(DisplayConn connection, int width, int height, int remap) throws IOException {
        super(new MonoOledSpiBus(connection, 128), width, height, remap);
    }

    /** Construct with the defaults 128 x 128 and the reset-value remap. */
    public SSD1327SpiMinimal(DisplayConn connection) throws IOException {
        this(connection, 128, HEIGHT, 0x00);
    }
}
