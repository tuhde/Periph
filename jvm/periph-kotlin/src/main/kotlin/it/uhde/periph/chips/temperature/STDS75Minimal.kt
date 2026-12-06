package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection

/**
 * STDS75 digital temperature sensor and thermal watchdog (STMicroelectronics) — minimal
 * interface.
 *
 * Selectable 9–12-bit resolution (0.5 °C down to 0.0625 °C, default 9 bit,
 * ±2 °C from −25 to +100 °C), continuous conversion (150 ms at 9 bit up to
 * 1200 ms at 12 bit). Registers are addressed through a 1-byte pointer;
 * `TEMP`, `THYS` and `TOS` are 16-bit big-endian, `CONF` is one byte. Eight addresses (0x48–0x4F) via `A2`/`A1`/`A0`.
 *
 * Construction makes no bus access: the power-on default (9-bit,
 * continuous conversion, comparator mode, active low, fault tolerance 1, `TOS` 80 °C, `THYS` 75 °C)
 * already serves the primary use case.
 *
 * @param connection configured I²C connection bound to the device (0x48–0x4F)
 */
open class STDS75Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** Default I²C address (`A2` = `A1` = `A0` = GND). Valid range 0x48–0x4F. */
        const val DEFAULT_ADDRESS = 0x48

        // Register pointers.
        const val REG_TEMP = 0x00
        const val REG_CONF = 0x01
        const val REG_THYS = 0x02
        const val REG_TOS = 0x03

        const val TEMP_LSB_C = 1.0 / 256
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

    /** Read the signed 16-bit `TEMP` register value. */
    protected fun readRawCount(): Int = Register.toSigned(readWord(REG_TEMP), 16)

    /**
     * Read the temperature (two's-complement `TEMP` word / 256; the LSB follows the
     * resolution, 0.5 °C at the default 9 bit).
     *
     * @return temperature in °C
     */
    fun readTemperature(): Double = readRawCount() * TEMP_LSB_C
}
