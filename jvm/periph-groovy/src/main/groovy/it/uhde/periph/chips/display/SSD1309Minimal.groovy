package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.DisplayConn

import java.io.IOException

import groovy.transform.CompileStatic

/**
 * SSD1309 128 x 64 OLED controller-driver — minimal driver (I2C).
 *
 * <p>A thin subclass of {@link SSD1306Minimal}: command-compatible, so framebuffer, drawing and transport are
 * inherited. The SSD1309 has no charge pump: the panel supply VCC (7..16 V) comes from the board, {@code 0x8D} is
 * never sent and {@code externalVcc} must be true. The initialization writes the SSD1309 reset values (oscillator
 * {@code 0x70}, VCOMH {@code 0x34}).
 */
@CompileStatic
class SSD1309Minimal extends SSD1306Minimal {

    /** The SSD1309 initialization profile: no charge pump, oscillator 0x70, VCOMH 0x34. */
    static final Profile PROFILE_1309 = new Profile(-1, -1, 0x70, 0x22, 0x34, 0)

    /**
     * Construct the driver and run the initialisation sequence (about 100 ms).
     *
     * @param connection  connection at 0x3C or 0x3D
     * @param width       visible columns, 1..128
     * @param height      rows, a multiple of 8, 16..64
     * @param externalVcc must be true (the chip has no charge pump)
     * @throws IllegalArgumentException if an argument is out of range or externalVcc is false
     * @throws IOException              if a transfer fails
     */
    SSD1309Minimal(Connection connection, int width, int height, boolean externalVcc) throws IOException {
        this(new MonoOledI2cBus(connection), width, height, externalVcc)
    }

    /** Construct with the defaults 128 x 64 and external VCC. */
    SSD1309Minimal(Connection connection) throws IOException {
        this(connection, 128, HEIGHT, true)
    }

    /** Construct on an explicit transport (used by the SPI classes). */
    protected SSD1309Minimal(MonoOledBus bus, int width, int height, boolean externalVcc) throws IOException {
        super(bus, width, height, require(externalVcc), PROFILE_1309)
    }

    static boolean require(boolean externalVcc) {
        if (!externalVcc) throw new IllegalArgumentException("the SSD1309 has no charge pump: externalVcc must be true")
        return true
    }
}
