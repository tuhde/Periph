package it.uhde.periph.chips.pressure

import groovy.transform.CompileStatic
import it.uhde.periph.connection.RegisterConnection

/**
 * BMP180 — digital barometric pressure and temperature sensor (minimal driver).
 *
 * The BMP180 is the function-compatible successor of the BMP085 (same registers, chip ID,
 * calibration layout and compensation); this class extends {@link Bmp085Minimal} and only changes
 * the chip name used in error messages. Pressure is in Pa, temperature in °C.
 */
@CompileStatic
class Bmp180Minimal extends Bmp085Minimal {

    Bmp180Minimal(RegisterConnection connection) {
        super(connection)
    }

    @Override
    protected String chipName() {
        return "BMP180"
    }
}
