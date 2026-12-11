package it.uhde.periph.chips.humidity

import it.uhde.periph.connection.Connection
import java.io.IOException

/**
 * HDC1080 full driver — single values, resolution, heater, battery flag, serial ID and the
 * manufacturer/device ID registers. Extends [HDC10xxFull], the full
 * interface shared with the HDC1008.
 *
 * @param connection plain I²C connection bound to 0x40
 */
open class HDC1080Full(connection: Connection) : HDC10xxFull(connection) {

    override val chipName: String get() = "HDC1080"

    private fun readWord(reg: Int): Int {
        connection.write(byteArrayOf(reg.toByte()))
        val d = connection.read(2)
        return ((d[0].toInt() and 0xFF) shl 8) or (d[1].toInt() and 0xFF)
    }

    /** Read the manufacturer ID register 0xFE (0x5449 = Texas Instruments). */
    fun manufacturerId(): Int = readWord(0xFE)

    /** Read the device ID register 0xFF (0x1050 for the HDC1080). */
    fun deviceId(): Int = readWord(0xFF)
}
