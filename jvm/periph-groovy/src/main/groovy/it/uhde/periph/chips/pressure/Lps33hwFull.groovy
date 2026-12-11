package it.uhde.periph.chips.pressure

import groovy.transform.CompileStatic
import it.uhde.periph.connection.RegisterConnection

/**
 * LPS33HW — full driver. Extends {@link Lps22hbFull} (the LPS33HW is
 * register-compatible with the LPS22HB) with the LPS33HW chip name in error messages.
 */
@CompileStatic
class Lps33hwFull extends Lps22hbFull {

    Lps33hwFull(RegisterConnection connection) {
        super(connection)
    }

    @Override
    protected String chipName() {
        return "LPS33HW"
    }
}
