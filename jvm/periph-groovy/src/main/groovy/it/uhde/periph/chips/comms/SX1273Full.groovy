package it.uhde.periph.chips.comms

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection;
import it.uhde.periph.connection.OutputPin;

import java.io.IOException;

/** SX1273 LoRa transceiver — full interface. Identical to {@link SX1272Full} but limited to SF 6–9. */
@CompileStatic
public class SX1273Full extends SX1272Full {

    /**
     * Create the driver without a RESET pin.
     *
     * @param connection  configured SPI connection
     * @param frequencyHz carrier frequency in Hz (860 MHz to 1020 MHz)
     * @param paBoost     true for the PA_BOOST pin, false for RFO
     * @throws IOException if {@code RegVersion} is not 0x22 or the bus fails
     */
    public SX1273Full(Connection connection, long frequencyHz, boolean paBoost) throws IOException {
        this(connection, frequencyHz, paBoost, null);
    }

    /**
     * Create the driver.
     *
     * @param connection  configured SPI connection; its {@code intPin()} (DIO0) is optional
     * @param frequencyHz carrier frequency in Hz (860 MHz to 1020 MHz)
     * @param paBoost     true for the PA_BOOST pin, false for RFO
     * @param resetPin    optional RESET output (active high; null if not wired)
     * @throws IOException if {@code RegVersion} is not 0x22 or the bus fails
     */
    public SX1273Full(Connection connection, long frequencyHz, boolean paBoost, OutputPin resetPin) throws IOException {
        super(connection, frequencyHz, paBoost, 9, resetPin);
    }
}
