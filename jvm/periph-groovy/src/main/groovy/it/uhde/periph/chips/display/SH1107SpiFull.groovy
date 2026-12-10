package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.DisplayConn

/**
 * SH1107 over 4-wire SPI — full driver (see {@link SH1107Full}; {@code readStatus()} and {@code readPage()} throw
 * {@link UnsupportedOperationException} because SPI is write-only).
 */
@CompileStatic
class SH1107SpiFull extends SH1107Full {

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
    SH1107SpiFull(DisplayConn connection, int width, int height, boolean internalDcdc)
            throws IOException {
        super(new MonoOledSpiBus(connection, 128), width, height, internalDcdc)
    }

    /** Construct with the defaults 128 x 128 and the internal DC-DC. */
    SH1107SpiFull(DisplayConn connection) throws IOException {
        this(connection, 128, HEIGHT, true)
    }
}
