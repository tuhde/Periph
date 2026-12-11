package it.uhde.periph.chips.pressure;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * BMP180 — full driver: oversampling control, altitude calculation, sea-level pressure derivation, chip ID read-back and soft reset.
 *
 * <p>The BMP180 is the function-compatible successor of the BMP085 (same registers, chip ID,
 * calibration layout and compensation); this class extends {@link Bmp085Full} and only changes
 * the chip name used in error messages. Pressure is in Pa, temperature in °C.
 */
public class Bmp180Full extends Bmp085Full {

    /**
     * Verify the chip ID and read the calibration coefficients.
     *
     * @param connection I²C connection bound to address 0x77
     * @throws IOException on I²C error, wrong chip ID or invalid calibration data
     */
    public Bmp180Full(RegisterConnection connection) throws IOException {
        super(connection);
    }

    @Override
    protected String chipName() {
        return "BMP180";
    }
}
