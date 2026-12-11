package it.uhde.periph.chips.pressure

import groovy.transform.CompileStatic
import it.uhde.periph.connection.RegisterConnection

/**
 * BMP180 — full driver: oversampling control, altitude calculation, sea-level pressure derivation, chip ID read-back and soft reset.
 *
 * The BMP180 is the function-compatible successor of the BMP085 (same registers, chip ID,
 * calibration layout and compensation); this class extends {@link Bmp085Full} and only changes
 * the chip name used in error messages. Pressure is in Pa, temperature in °C.
 */
@CompileStatic
class Bmp180Full extends Bmp085Full {

    Bmp180Full(RegisterConnection connection) {
        super(connection)
    }

    @Override
    protected String chipName() {
        return "BMP180"
    }
}
