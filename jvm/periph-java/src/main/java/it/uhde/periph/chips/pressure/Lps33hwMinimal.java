package it.uhde.periph.chips.pressure;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * LPS33HW — water-resistant MEMS absolute pressure sensor (minimal driver).
 *
 * <p>Register- and wire-compatible with the LPS22HB; this class only changes the
 * chip name used in error messages. I²C address 0x5C (SA0=GND) or 0x5D (SA0=VDD).
 */
public class Lps33hwMinimal extends Lps22hbMinimal {

    /**
     * Verify the chip ID, soft-reset, and apply the default configuration.
     *
     * @param connection I²C connection bound to address 0x5C
     * @throws IOException on I²C error or wrong chip ID
     */
    public Lps33hwMinimal(RegisterConnection connection) throws IOException {
        super(connection);
    }

    @Override
    protected String chipName() {
        return "LPS33HW";
    }
}
