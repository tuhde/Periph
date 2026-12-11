package it.uhde.periph.chips.pressure

import it.uhde.periph.connection.RegisterConnection

/**
 * BMP180 — digital barometric pressure and temperature sensor (minimal driver).
 *
 * The BMP180 is the function-compatible successor of the BMP085 (same registers, chip ID,
 * calibration layout and compensation); this class extends [Bmp085Minimal] and only changes the
 * chip name used in error messages. Pressure is in Pa, temperature in °C.
 */
open class Bmp180Minimal(connection: RegisterConnection) : Bmp085Minimal(connection) {

    override val chipName: String get() = "BMP180"

    companion object {
        // Same constants as the BMP085, re-exported under this class.
        const val REG_CAL_START = Bmp085Minimal.REG_CAL_START
        const val REG_ID = Bmp085Minimal.REG_ID
        const val REG_SOFT_RST = Bmp085Minimal.REG_SOFT_RST
        const val REG_CTRL_MEAS = Bmp085Minimal.REG_CTRL_MEAS
        const val REG_OUT_MSB = Bmp085Minimal.REG_OUT_MSB
        const val CMD_TEMP = Bmp085Minimal.CMD_TEMP
        const val CMD_PRES_OSS = Bmp085Minimal.CMD_PRES_OSS
        const val CHIP_ID = Bmp085Minimal.CHIP_ID
    }
}
