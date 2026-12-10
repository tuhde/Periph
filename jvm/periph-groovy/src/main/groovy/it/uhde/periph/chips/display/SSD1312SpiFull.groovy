package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.DisplayConn

import java.io.IOException

import groovy.transform.CompileStatic

/** SSD1312 over 4-wire SPI — full driver (see {@link SSD1312Full}). */
@CompileStatic
class SSD1312SpiFull extends SSD1312Full {

    /**
     * Construct the driver and run the initialisation sequence (about 120 ms).
     *
     * @param connection   display connection
     * @param width        visible columns, 1..128
     * @param height       rows, a multiple of 8, 16..64
     * @param externalVcc  true when the board supplies VCC (the charge pump stays off)
     * @param internalIref true to select the internal IREF
     * @throws IllegalArgumentException if an argument is out of range
     * @throws IOException              if a transfer fails
     */
    SSD1312SpiFull(DisplayConn connection, int width, int height, boolean externalVcc,
                          boolean internalIref) throws IOException {
        super(new MonoOledSpiBus(connection), width, height, externalVcc, internalIref)
    }

    /** Construct with the defaults 128 x 64, the internal charge pump and the external IREF. */
    SSD1312SpiFull(DisplayConn connection) throws IOException {
        this(connection, 128, HEIGHT, false, false)
    }
}
