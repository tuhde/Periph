package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * TMP007 contactless infrared thermopile temperature sensor (Texas Instruments) — minimal interface.
 *
 * Measures the thermopile voltage and its own die temperature and computes the object temperature
 * on chip with factory calibration coefficients. Object and die temperature are 14-bit values with
 * 0.03125 °C/LSB (range ±256 °C). All registers are 16-bit big-endian words behind a 1-byte
 * pointer. Eight addresses (`0x40`–`0x47`) via `ADR1`/`ADR0`.
 *
 * Construction verifies the device ID (`0x0078`) and leaves the power-on configuration untouched
 * (conversion on, 4 averages, transient correction on). The first temperature read waits for the
 * first conversion.
 *
 * @param connection configured I²C connection bound to the device (0x40–0x47)
 * @throws IOException on bus error or if the device ID is not 0x0078
 */
open class TMP007Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** Default I²C address (`ADR1` = `ADR0` = GND). Valid range 0x40–0x47. */
        const val DEFAULT_ADDRESS = 0x40

        const val REG_SENSOR_VOLTAGE = 0x00
        const val REG_TDIE = 0x01
        const val REG_CONFIG = 0x02
        const val REG_TOBJ = 0x03
        const val REG_STATUS = 0x04
        const val REG_STATUS_MASK = 0x05
        const val REG_TOBJ_HIGH = 0x06
        const val REG_TOBJ_LOW = 0x07
        const val REG_TDIE_HIGH = 0x08
        const val REG_TDIE_LOW = 0x09
        const val REG_DEVICE_ID = 0x1F

        const val DEVICE_ID = 0x0078
        const val STATUS_CRTF = 0x4000
        const val TEMP_LSB_C = 0.03125
    }

    protected var resultReady = false

    init {
        if (readWord(REG_DEVICE_ID) != DEVICE_ID) throw IOException("TMP007: unexpected device ID")
    }

    protected fun readWord(reg: Int): Int {
        val b = connection.read(reg, 2)
        return ((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)
    }

    protected fun writeWord(reg: Int, value: Int) {
        connection.write(reg, byteArrayOf((value shr 8).toByte(), value.toByte()))
    }

    /** After power-up, reset or a CONFIG write the first result appears after one conversion time; CRTF flags it. */
    protected fun waitReady() {
        if (resultReady) return
        for (i in 0 until 450) {
            if ((readWord(REG_STATUS) and STATUS_CRTF) != 0) break
            Thread.sleep(10)
        }
        resultReady = true
    }

    /**
     * Read the object temperature; the first call waits for the first conversion.
     *
     * @return object temperature in °C (0.03125 °C resolution)
     * @throws IOException on bus error
     * @throws IllegalStateException if the result is flagged invalid (`nDV`)
     */
    fun objectTemperature(): Double {
        waitReady()
        val word = readWord(REG_TOBJ)
        check((word and 0x0001) == 0) { "TMP007: object temperature invalid (nDV)" }
        return (Register.toSigned(word, 16) shr 2) * TEMP_LSB_C
    }

    /**
     * Read the die (sensor package) temperature.
     *
     * @return die temperature in °C (0.03125 °C resolution)
     * @throws IOException on bus error
     */
    fun dieTemperature(): Double {
        waitReady()
        return (Register.toSigned(readWord(REG_TDIE), 16) shr 2) * TEMP_LSB_C
    }
}
