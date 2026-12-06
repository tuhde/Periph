package it.uhde.periph.chips.gyroscope

import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * FXAS21002C three-axis MEMS gyroscope (NXP) — minimal interface.
 *
 * 16-bit angular rate on X, Y and Z (big-endian, MSB at the lower address)
 * behind I²C address 0x20 (SA0 = GND) or 0x21 (SA0 = VDDIO); SPI uses mode 0.
 * Every register access auto-increments the register address, so one 6-byte
 * burst at `0x01` reads all three axes.
 *
 * Default configuration (baked in at construction):
 * - ±250 dps full scale (7.8125 mdps/LSB), 100 Hz ODR, LPF code 0 (32 Hz), HPF off
 * - FIFO off, no interrupts
 * - Active mode after the 70 ms start-up wait (1/ODR + 60 ms)
 *
 * @param connection RegisterConnection (I²C, SMBus or SPI) bound to the device
 */
open class FXAS21002CMinimal constructor(
    protected val connection: RegisterConnection
) {
    companion object {
        const val REG_OUT_X_MSB = 0x01
        const val REG_DR_STATUS = 0x07
        const val REG_F_STATUS = 0x08
        const val REG_F_SETUP = 0x09
        const val REG_INT_SRC_FLAG = 0x0B
        const val REG_WHO_AM_I = 0x0C
        const val REG_CTRL_REG0 = 0x0D
        const val REG_RT_CFG = 0x0E
        const val REG_RT_SRC = 0x0F
        const val REG_RT_THS = 0x10
        const val REG_RT_COUNT = 0x11
        const val REG_TEMP = 0x12
        const val REG_CTRL_REG1 = 0x13
        const val REG_CTRL_REG2 = 0x14
        const val REG_CTRL_REG3 = 0x15

        const val WHO_AM_I_VALUE = 0xD7
        const val CTRL_REG0_DEFAULT = 0x03 // FS = 11 (±250 dps), BW = 00, HPF off
        const val CTRL_REG1_DEFAULT = 0x0C // DR = 011 (100 Hz), Standby
        const val MODE_MASK = 0x03
        const val ACTIVE = 0x02
        const val READY = 0x01

        const val DPS_TO_RAD = Math.PI / 180.0
    }

    protected var fullScale: Int = 250
    protected var doubleRange: Boolean = false
    protected var odr: Double = 100.0

    init {
        init()
    }

    /**
     * Run the datasheet initialization sequence (also used to resume after a
     * software reset): verify `WHO_AM_I`, write the defaults in Standby, then
     * enter Active mode and wait 1/ODR + 60 ms.
     *
     * @throws IOException on bus error or a wrong `WHO_AM_I`
     */
    fun init() {
        val who = readReg(REG_WHO_AM_I)
        if (who != WHO_AM_I_VALUE) {
            throw IOException(String.format("FXAS21002C not found: WHO_AM_I expected 0xD7, got 0x%02X", who))
        }
        fullScale = 250
        doubleRange = false
        odr = 100.0
        // CTRL_REG0/1 may only change in Standby: write the defaults there, then go Active.
        writeReg(REG_CTRL_REG0, CTRL_REG0_DEFAULT)
        writeReg(REG_CTRL_REG1, CTRL_REG1_DEFAULT)
        writeReg(REG_CTRL_REG1, CTRL_REG1_DEFAULT or ACTIVE)
        sleepMs(70)
    }

    /**
     * Read the angular rate on all three axes as a single 6-byte burst
     * (`OUT_X_MSB`..`OUT_Z_LSB`, big-endian).
     *
     * @return `[x, y, z]` in rad/s
     * @throws IOException on bus error
     */
    fun gyro(): DoubleArray {
        val raw = readCounts()
        val scale = sensitivityMdps() * 1e-3 * DPS_TO_RAD
        return doubleArrayOf(raw[0] * scale, raw[1] * scale, raw[2] * scale)
    }

    // --- Helpers shared with FXAS21002CFull -----------------------------------

    /** Sleep for [ms] milliseconds. */
    protected fun sleepMs(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /** Read one register (0-255). */
    protected fun readReg(reg: Int): Int = connection.read(reg, 1)[0].toInt() and 0xFF

    /** Write one register. */
    protected fun writeReg(reg: Int, value: Int) {
        connection.write(reg, byteArrayOf(value.toByte()))
    }

    /** Read-modify-write: clear [mask], OR in [value]. */
    protected fun modify(reg: Int, mask: Int, value: Int) {
        val cur = readReg(reg)
        writeReg(reg, (cur and mask.inv() and 0xFF) or (value and mask))
    }

    /** Read the three raw signed counts (big-endian burst at `0x01`). */
    protected fun readCounts(): IntArray {
        val d = connection.read(REG_OUT_X_MSB, 6)
        return IntArray(3) { i ->
            Register.toSigned(((d[2 * i].toInt() and 0xFF) shl 8) or (d[2 * i + 1].toInt() and 0xFF), 16)
        }
    }

    /** Sensitivity in mdps/LSB at the current full scale. */
    protected fun sensitivityMdps(): Double {
        val base = when (fullScale) {
            250 -> 7.8125
            500 -> 15.625
            1000 -> 31.25
            else -> 62.5
        }
        return if (doubleRange) base * 2 else base
    }

    /** Standby/Ready to Active transition time in ms (1/ODR + 60 ms, or + 5 ms from Ready). */
    protected fun activeWaitMs(fromReady: Boolean): Long =
        Math.ceil(1000.0 / odr + (if (fromReady) 5 else 60)).toLong()
}
