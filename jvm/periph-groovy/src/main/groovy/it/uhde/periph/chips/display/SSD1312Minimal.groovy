package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.DisplayConn

import java.io.IOException

import groovy.transform.CompileStatic

/**
 * SSD1312 128 x 64 OLED controller-driver — minimal driver (I2C).
 *
 * <p>A thin subclass of {@link SSD1306Minimal}: framebuffer, drawing and transport are inherited. The
 * initialization differs: a 20 ms wait (t0) before the reset pulse, the charge pump byte {@code 0x8D 0x12},
 * {@code 0xD9 0x22} in units of 2 DCLK and an optional internal IREF ({@code 0xAD 0x50}). {@code show()} always uses
 * page addressing.
 */
@CompileStatic
class SSD1312Minimal extends SSD1306Minimal {

    /**
     * Construct the driver and run the initialisation sequence (about 120 ms).
     *
     * @param connection   connection at 0x3C or 0x3D
     * @param width        visible columns, 1..128
     * @param height       rows, a multiple of 8, 16..64
     * @param externalVcc  true when the board supplies VCC (the charge pump stays off)
     * @param internalIref true to select the internal IREF
     * @throws IllegalArgumentException if width or height is out of range
     * @throws IOException              if a transfer fails
     */
    SSD1312Minimal(Connection connection, int width, int height, boolean externalVcc, boolean internalIref)
            throws IOException {
        this(new MonoOledI2cBus(connection), width, height, externalVcc, internalIref)
    }

    /** Construct with the defaults 128 x 64, the internal charge pump and the external IREF. */
    SSD1312Minimal(Connection connection) throws IOException {
        this(connection, 128, HEIGHT, false, false)
    }

    /** Construct on an explicit transport (used by the SPI classes). */
    protected SSD1312Minimal(MonoOledBus bus, int width, int height, boolean externalVcc, boolean internalIref)
            throws IOException {
        super(bus, width, height, externalVcc, profile(internalIref))
    }

    /** The SSD1312 initialization profile: pump byte 0x12, 20 ms wait before the reset, optional IREF. */
    static Profile profile(boolean internalIref) {
        return internalIref ? new Profile(0x12, 0x10, 0x80, 0x22, 0x20, 20, 0xAD, 0x50)
                : new Profile(0x12, 0x10, 0x80, 0x22, 0x20, 20)
    }
}
