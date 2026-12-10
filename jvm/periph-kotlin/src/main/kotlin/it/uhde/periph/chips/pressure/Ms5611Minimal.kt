package it.uhde.periph.chips.pressure

import it.uhde.periph.connection.Connection

/**
 * MS5611 — barometric pressure sensor (TE Connectivity), minimal driver.
 *
 * Shares the command set, PROM layout and CRC-4 of the MS5607; only the compensation constants differ.
 */
open class Ms5611Minimal(connection: Connection) : Ms5607Minimal(connection) {

    override val chipName: String get() = "MS5611"

    override val params: LongArray get() = longArrayOf(16, 15, 5, 2, 5, 4, 7, 1, 11, 2)

    companion object {
        fun crc4(words: IntArray): Int = Ms5607Minimal.crc4(words)
        const val CMD_RESET = Ms5607Minimal.CMD_RESET
        const val CMD_CONVERT_D1 = Ms5607Minimal.CMD_CONVERT_D1
        const val CMD_CONVERT_D2 = Ms5607Minimal.CMD_CONVERT_D2
        const val CMD_ADC_READ = Ms5607Minimal.CMD_ADC_READ
        const val CMD_PROM_READ = Ms5607Minimal.CMD_PROM_READ
    }
}
