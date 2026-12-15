package it.uhde.periph.chips.comms

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection;

import java.io.IOException;

/** SX1273 LoRa transceiver — minimal interface. Identical to {@link SX1272Minimal} but limited to SF 6–9. */
@CompileStatic
public class SX1273Minimal extends SX1272Minimal {

    /**
     * Create the driver; see {@link SX1272Minimal#SX1272Minimal(Connection, long, boolean)}.
     *
     * @param connection  configured SPI connection
     * @param frequencyHz carrier frequency in Hz (860 MHz to 1020 MHz)
     * @param paBoost     true for the PA_BOOST pin, false for RFO
     * @throws IOException if {@code RegVersion} is not 0x22 or the bus fails
     */
    public SX1273Minimal(Connection connection, long frequencyHz, boolean paBoost) throws IOException {
        super(connection, frequencyHz, paBoost, 9, null);
    }
}
