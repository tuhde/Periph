package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * MLX90614 infra-red thermometer (Melexis) — minimal interface.
 *
 * Object temperature −70…+380 °C and ambient −40…+125 °C with 0.02 °C
 * resolution. Every transfer is an SMBus word with a PEC (CRC-8, polynomial
 * `0x07`): read = `[SA+W][cmd][Sr][SA+R][LSB][MSB][PEC]`. The driver computes
 * and verifies the PEC itself, so it needs the 7-bit slave address the
 * connection is bound to. Keep the bus at 100 kHz or less.
 *
 * Construction makes no bus access; the factory EEPROM settings (emissivity
 * 1.0, filters, SMBus mode) are used as they are.
 *
 * @param connection I²C register connection bound to the device (1-byte register address)
 * @param address 7-bit slave address the connection uses (for the PEC)
 */
open class MLX90614Minimal @JvmOverloads constructor(
    protected val connection: RegisterConnection,
    address: Int = DEFAULT_ADDRESS,
) {

    /** 7-bit slave address used for the PEC. */
    protected val busAddress: Int = address and 0x7F

    companion object {
        /** Factory-default 7-bit slave address. */
        const val DEFAULT_ADDRESS = 0x5A

        const val CMD_RAM = 0x00
        const val CMD_EEPROM = 0x20
        const val CMD_FLAGS = 0xF0
        const val CMD_SLEEP = 0xFF
        const val RAM_TA = 0x06
        const val RAM_TOBJ1 = 0x07
        const val RAM_TOBJ2 = 0x08

        /**
         * SMBus PEC: CRC-8, polynomial x^8 + x^2 + x + 1, init 0.
         *
         * @param data bytes of the transfer (unsigned values 0–255)
         * @return PEC byte
         */
        @JvmStatic
        fun crc8(vararg data: Int): Int {
            var crc = 0
            for (b in data) {
                crc = crc xor (b and 0xFF)
                repeat(8) { crc = if (crc and 0x80 != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF }
            }
            return crc
        }
    }

    /** Read one word with PEC verification; throws [IOException] on a mismatch. */
    protected fun readWord(command: Int): Int {
        val b = connection.read(command, 3)
        val lsb = b[0].toInt() and 0xFF
        val msb = b[1].toInt() and 0xFF
        val pec = b[2].toInt() and 0xFF
        val saW = busAddress shl 1
        if (crc8(saW, command, saW or 1, lsb, msb) != pec &&
            !(command == CMD_FLAGS && crc8(saW or 1, command, lsb, msb) == pec)
        ) {
            throw IOException("MLX90614 PEC mismatch")
        }
        return lsb or (msb shl 8)
    }

    /** Write one word with PEC. */
    protected fun writeWord(command: Int, value: Int) {
        val lsb = value and 0xFF
        val msb = (value shr 8) and 0xFF
        connection.write(command, byteArrayOf(lsb.toByte(), msb.toByte(), crc8(busAddress shl 1, command, lsb, msb).toByte()))
    }

    /** Read a RAM temperature word in °C; throws [IOException] when the error flag is set. */
    protected fun readTemperature(ram: Int): Double {
        val w = readWord(CMD_RAM or ram)
        if (w and 0x8000 != 0) throw IOException("MLX90614 temperature error flag set")
        return w * 0.02 - 273.15
    }

    /**
     * Read the object temperature of IR zone 1 (`TOBJ1`).
     *
     * @return temperature in °C
     * @throws IOException on bus error, PEC mismatch or set error flag (bit 15)
     */
    fun readObjectTemperature(): Double = readTemperature(RAM_TOBJ1)
}
