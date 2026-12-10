package it.uhde.periph.chips.pressure

import groovy.transform.CompileStatic
import it.uhde.periph.connection.RegisterConnection

/**
 * LPS33HW — water-resistant MEMS absolute pressure sensor (minimal driver).
 *
 * Register- and wire-compatible with the LPS22HB; this class only changes the
 * chip name used in error messages. I²C address 0x5C (SA0=GND) or 0x5D (SA0=VDD).
 */
@CompileStatic
class Lps33hwMinimal extends Lps22hbMinimal {

    Lps33hwMinimal(RegisterConnection connection) {
        super(connection)
    }

    @Override
    protected String chipName() {
        return "LPS33HW"
    }
}
