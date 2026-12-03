package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection

/**
 * LM75B digital temperature sensor and thermal watchdog (NXP) — minimal
 * interface.
 *
 * 11-bit two's-complement temperature (0.125 °C per LSB, ±2 °C from −25 to
 * +100 °C), one conversion every 100 ms. Registers are addressed through a
 * 1-byte pointer; `Temp`, `Thyst` and `Tos` are 16-bit big-endian, `Conf` is
 * one byte. Eight addresses (0x48–0x4F) via `A2`/`A1`/`A0`.
 *
 * Construction makes no bus access: the power-on default (normal mode,
 * comparator OS active low, fault queue 1, `Tos` 80 °C, `Thyst` 75 °C)
 * already serves the primary use case.
 *
 * @param connection configured I²C connection bound to the device (0x48–0x4F)
 */
open class LM75BMinimal(protected val connection: RegisterConnection) {

    companion object {
        /** Default I²C address (`A2` = `A1` = `A0` = GND). Valid range 0x48–0x4F. */
        const val DEFAULT_ADDRESS = 0x48

        // Register pointers.
        const val REG_TEMP = 0x00
        const val REG_CONF = 0x01
        const val REG_THYST = 0x02
        const val REG_TOS = 0x03

        const val TEMP_LSB_C = 0.125
    }

    /** Read a 16-bit big-endian register as an unsigned value. */
    protected fun readWord(reg: Int): Int {
        val b = connection.read(reg, 2)
        return ((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)
    }

    /** Write a 16-bit big-endian register. */
    protected fun writeWord(reg: Int, value: Int) {
        connection.write(reg, byteArrayOf((value shr 8).toByte(), value.toByte()))
    }

    /** Read the signed 11-bit `Temp` count (D10…D0 in bits 15:5). */
    protected fun readRawCount(): Int = Register.toSigned(readWord(REG_TEMP) shr 5, 11)

    /**
     * Read the temperature (11-bit two's complement, 0.125 °C per LSB).
     *
     * @return temperature in °C
     */
    fun readTemperature(): Double = readRawCount() * TEMP_LSB_C
}
