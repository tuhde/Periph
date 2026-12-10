package it.uhde.periph.chips.pressure;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * LPS33HW — full driver. Extends {@link Lps22hbFull} (the LPS33HW is
 * register-compatible with the LPS22HB) with the LPS33HW chip name in error messages.
 */
public class Lps33hwFull extends Lps22hbFull {

    /**
     * Verify the chip ID, soft-reset, and apply the default configuration.
     *
     * @param connection I²C connection bound to address 0x5C
     * @throws IOException on I²C error or wrong chip ID
     */
    public Lps33hwFull(RegisterConnection connection) throws IOException {
        super(connection);
    }

    @Override
    protected String chipName() {
        return "LPS33HW";
    }
}
