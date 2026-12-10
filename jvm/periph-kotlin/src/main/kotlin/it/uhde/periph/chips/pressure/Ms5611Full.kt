package it.uhde.periph.chips.pressure

import it.uhde.periph.connection.Connection

/**
 * MS5611 — barometric pressure sensor (TE Connectivity), full driver.
 *
 * Shares the command set, PROM layout and CRC-4 of the MS5607; only the compensation constants differ.
 */
class Ms5611Full(connection: Connection) : Ms5607Full(connection) {

    override val chipName: String get() = "MS5611"

    override val params: LongArray get() = longArrayOf(16, 15, 5, 2, 5, 4, 7, 1, 11, 2)

    companion object {
        const val PRESSURE = Ms5607Full.PRESSURE
        const val TEMPERATURE = Ms5607Full.TEMPERATURE
    }
}
