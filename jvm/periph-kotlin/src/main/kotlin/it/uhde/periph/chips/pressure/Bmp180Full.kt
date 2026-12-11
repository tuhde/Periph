package it.uhde.periph.chips.pressure

import it.uhde.periph.connection.RegisterConnection

/**
 * BMP180 — full driver: oversampling control, altitude calculation, sea-level pressure derivation, chip ID read-back and soft reset.
 *
 * The BMP180 is the function-compatible successor of the BMP085 (same registers, chip ID,
 * calibration layout and compensation); this class extends [Bmp085Full] and only changes the
 * chip name used in error messages. Pressure is in Pa, temperature in °C.
 */
class Bmp180Full(connection: RegisterConnection) : Bmp085Full(connection) {

    override val chipName: String get() = "BMP180"

    companion object {
        // Same constants as the BMP085, re-exported under this class.
        const val OSS_ULP = Bmp085Full.OSS_ULP
        const val OSS_STANDARD = Bmp085Full.OSS_STANDARD
        const val OSS_HIGH_RES = Bmp085Full.OSS_HIGH_RES
        const val OSS_ULTRA_HIGH_RES = Bmp085Full.OSS_ULTRA_HIGH_RES
    }
}
