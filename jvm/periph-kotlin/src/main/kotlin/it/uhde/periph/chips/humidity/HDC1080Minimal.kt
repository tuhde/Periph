package it.uhde.periph.chips.humidity

import it.uhde.periph.connection.Connection

/**
 * HDC1080 — low-power digital humidity and temperature sensor (Texas Instruments), minimal driver.
 *
 * [init] writes the configuration 0x1000 (14-bit T and RH, sequence mode, heater off). Each
 * [read] triggers one sequence measurement (pointer 0x00), polls the NACKed read header (timeout
 * 50 ms) and converts the temperature and humidity words. I²C address 0x40 (fixed).
 *
 * ## Configuration defaults
 * - Nothing is written at construction
 * - 14-bit temperature and humidity, sequence mode (temperature first), heater off
 *
 * The HDC1080 shares the HDC1008 register map and measurement sequence, so it reuses the
 * HDC1008 driver.
 *
 * @param connection plain I²C connection bound to 0x40
 */
open class HDC1080Minimal(connection: Connection) : HDC1008Minimal(connection) {
    companion object {
        const val REG_TEMPERATURE = HDC1008Minimal.REG_TEMPERATURE
        const val REG_HUMIDITY = HDC1008Minimal.REG_HUMIDITY
        const val REG_CONFIG = HDC1008Minimal.REG_CONFIG
        const val REG_SERIAL1 = HDC1008Minimal.REG_SERIAL1
        const val CFG_RST = HDC1008Minimal.CFG_RST
        const val CFG_HEAT = HDC1008Minimal.CFG_HEAT
        const val CFG_MODE = HDC1008Minimal.CFG_MODE
        const val CFG_BTST = HDC1008Minimal.CFG_BTST
        const val CFG_TRES = HDC1008Minimal.CFG_TRES
        const val CFG_HRES = HDC1008Minimal.CFG_HRES
        const val CONFIG_DEFAULT = HDC1008Minimal.CONFIG_DEFAULT
        const val POLL_ATTEMPTS = HDC1008Minimal.POLL_ATTEMPTS
        const val REG_MANUFACTURER_ID = 0xFE
        const val REG_DEVICE_ID   = 0xFF

        fun toTemperature(raw: Int): Double = HDC1008Minimal.toTemperature(raw)

        fun toHumidity(raw: Int): Double = HDC1008Minimal.toHumidity(raw)
    }

    override val chipName: String get() = "HDC1080"
}
