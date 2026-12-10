package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.DisplayConn

import java.io.IOException

import groovy.transform.CompileStatic

/** SSD1309 over 4-wire SPI — full driver (see {@link SSD1309Full}). */
@CompileStatic
class SSD1309SpiFull extends SSD1309Full {

    /**
     * Construct the driver and run the initialisation sequence (about 100 ms).
     *
     * @param connection  display connection
     * @param width       visible columns, 1..128
     * @param height      rows, a multiple of 8, 16..64
     * @param externalVcc must be true
     * @throws IllegalArgumentException if an argument is out of range or externalVcc is false
     * @throws IOException              if a transfer fails
     */
    SSD1309SpiFull(DisplayConn connection, int width, int height, boolean externalVcc) throws IOException {
        super(new MonoOledSpiBus(connection), width, height, externalVcc)
    }

    /** Construct with the defaults 128 x 64 and external VCC. */
    SSD1309SpiFull(DisplayConn connection) throws IOException {
        this(connection, 128, HEIGHT, true)
    }
}
