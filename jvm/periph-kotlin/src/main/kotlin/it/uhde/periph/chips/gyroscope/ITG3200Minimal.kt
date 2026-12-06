package it.uhde.periph.chips.gyroscope

import it.uhde.periph.connection.RegisterConnection

/**
 * ITG3200 three-axis MEMS gyroscope (InvenSense) — minimal interface.
 *
 * Three 16-bit ADCs, fixed full-scale range of ±2000 °/s (14.375 LSB per °/s), programmable
 * low-pass filter and sample rate, die temperature, selectable clock source and a data-ready /
 * PLL-ready interrupt. Address `0x68` (`AD0` = 0) or `0x69`.
 *
 * Construction writes the working configuration: `DLPF_FS` = 0x18 (±2000 °/s, 256 Hz, 8 kHz
 * internal rate), `SMPLRT_DIV` = 7 (1 kHz output rate) and `PWR_MGM` = 0x01 (PLL on the X gyro).
 * Wait at least 20 ms after power-on first.
 *
 * @param connection configured I²C connection bound to the device (0x68 or 0x69)
 */
open class ITG3200Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** Default I²C address (`AD0` = GND). The other valid address is 0x69. */
        const val DEFAULT_ADDRESS = 0x68

        const val REG_WHO_AM_I = 0x00
        const val REG_SMPLRT_DIV = 0x15
        const val REG_DLPF_FS = 0x16
        const val REG_INT_CFG = 0x17
        const val REG_INT_STATUS = 0x1A
        const val REG_TEMP_OUT_H = 0x1B
        const val REG_GYRO_XOUT_H = 0x1D
        const val REG_PWR_MGM = 0x3E

        const val FS_SEL = 0x18 // ±2000 °/s, must always be written
        const val PWR_PLL_X = 0x01
        const val DEFAULT_DIV = 7 // 1 kHz output rate at the 8 kHz internal rate
        const val SENSITIVITY = 14.375 // LSB per °/s
    }

    protected val zeroOffset = DoubleArray(3)
    protected var dlpfCode = 0
    protected var div = DEFAULT_DIV
    protected var intCfg = 0
    protected var pwr = PWR_PLL_X

    init {
        applyDefaults()
    }

    /** Write the defaults and wait for the PLL. */
    protected fun applyDefaults() {
        dlpfCode = 0
        div = DEFAULT_DIV
        intCfg = 0
        pwr = PWR_PLL_X
        writeReg(REG_DLPF_FS, FS_SEL or dlpfCode)
        writeReg(REG_SMPLRT_DIV, div)
        writeReg(REG_PWR_MGM, pwr)
        Thread.sleep(1) // PLL settling
    }

    protected fun writeReg(reg: Int, value: Int) {
        connection.write(reg, byteArrayOf(value.toByte()))
    }

    protected fun readReg(reg: Int): Int = connection.read(reg, 1)[0].toInt() and 0xFF

    /** Read consecutive big-endian signed 16-bit words. */
    protected fun readCounts(reg: Int, words: Int): IntArray {
        val b = connection.read(reg, words * 2)
        return IntArray(words) { i ->
            (((b[2 * i].toInt() and 0xFF) shl 8) or (b[2 * i + 1].toInt() and 0xFF)).toShort().toInt()
        }
    }

    /**
     * Read the angular rates of all three axes in one 6-byte burst.
     *
     * @return `[x, y, z]` in °/s, minus the software zero-rate zeroOffset
     */
    fun readGyro(): DoubleArray {
        val c = readCounts(REG_GYRO_XOUT_H, 3)
        return doubleArrayOf(
            c[0] / SENSITIVITY - zeroOffset[0],
            c[1] / SENSITIVITY - zeroOffset[1],
            c[2] / SENSITIVITY - zeroOffset[2],
        )
    }
}
