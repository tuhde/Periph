package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.DisplayConn

import java.io.IOException

import groovy.transform.CompileStatic

/** SSD1315 over 4-wire SPI — minimal driver (see {@link SSD1315Minimal}). SPI mode 0, up to 10 MHz (4 MHz recommended). */
@CompileStatic
class SSD1315SpiMinimal extends SSD1315Minimal {

    /**
     * Construct the driver and run the initialisation sequence (about 120 ms).
     *
     * @param connection   display connection
     * @param width        visible columns, 1..128
     * @param height       rows, a multiple of 8, 16..64
     * @param externalVcc  true when the board supplies VCC (the charge pump stays off)
     * @param internalIref {@link #IREF_EXTERNAL}, {@link #IREF_19_UA} or {@link #IREF_30_UA}
     * @throws IllegalArgumentException if an argument is out of range
     * @throws IOException              if a transfer fails
     */
    SSD1315SpiMinimal(DisplayConn connection, int width, int height, boolean externalVcc, int internalIref)
            throws IOException {
        super(new MonoOledSpiBus(connection), width, height, externalVcc, internalIref)
    }

    /** Construct with the defaults 128 x 64, the internal charge pump and the external IREF. */
    SSD1315SpiMinimal(DisplayConn connection) throws IOException {
        this(connection, 128, HEIGHT, false, IREF_EXTERNAL)
    }
}
