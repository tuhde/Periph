package it.uhde.periph.chips.imu

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * LSM6DSL — 6-axis inertial measurement unit (STMicroelectronics), minimal driver.
 *
 * Provides 3-axis acceleration and 3-axis angular rate with no configuration beyond the
 * connection. The constructor runs the initialisation sequence: soft reset, `WHO_AM_I` check,
 * block data update and address auto-increment on, both sensors on. I3C, the I²C master (sensor
 * hub) and 3-wire SPI are out of scope.
 *
 * I²C address: 0x6A (SA0=GND), 0x6B (SA0=VDD_IO); SPI uses mode 3, read bit 0x80 and no
 * multi-byte bit.
 *
 * ## Configuration defaults
 * - Accelerometer ±2 g, gyroscope ±250 dps
 * - Both output data rates 104 Hz, high-performance mode
 * - FIFO bypass, all interrupt routes off, embedded functions off
 *
 * @throws IOException on bus error, reset timeout or if `WHO_AM_I` is not 0x6A
 */
open class LSM6DSLMinimal @JvmOverloads constructor(
    protected val connection: RegisterConnection
) {
    companion object {
        const val REG_FUNC_CFG_ACCESS = 0x01
        const val REG_FIFO_CTRL1      = 0x06
        const val REG_FIFO_CTRL2      = 0x07
        const val REG_FIFO_CTRL3      = 0x08
        const val REG_FIFO_CTRL4      = 0x09
        const val REG_FIFO_CTRL5      = 0x0A
        const val REG_DRDY_PULSE_CFG  = 0x0B
        const val REG_INT1_CTRL       = 0x0D
        const val REG_INT2_CTRL       = 0x0E
        const val REG_WHO_AM_I        = 0x0F
        const val REG_CTRL1_XL        = 0x10
        const val REG_CTRL2_G         = 0x11
        const val REG_CTRL3_C         = 0x12
        const val REG_CTRL4_C         = 0x13
        const val REG_CTRL5_C         = 0x14
        const val REG_CTRL6_C         = 0x15
        const val REG_CTRL7_G         = 0x16
        const val REG_CTRL8_XL        = 0x17
        const val REG_CTRL10_C        = 0x19
        const val REG_WAKE_UP_SRC     = 0x1B
        const val REG_TAP_SRC         = 0x1C
        const val REG_D6D_SRC         = 0x1D
        const val REG_STATUS          = 0x1E
        const val REG_OUT_TEMP_L      = 0x20
        const val REG_OUTX_L_G        = 0x22
        const val REG_OUTX_L_XL       = 0x28
        const val REG_FIFO_STATUS1    = 0x3A
        const val REG_FIFO_STATUS2    = 0x3B
        const val REG_FIFO_STATUS3    = 0x3C
        const val REG_FIFO_DATA_OUT_L = 0x3E
        const val REG_TIMESTAMP0      = 0x40
        const val REG_TIMESTAMP2      = 0x42
        const val REG_STEP_COUNTER    = 0x4B
        const val REG_FUNC_SRC1       = 0x53
        const val REG_TAP_CFG         = 0x58
        const val REG_TAP_THS_6D      = 0x59
        const val REG_INT_DUR2        = 0x5A
        const val REG_WAKE_UP_THS     = 0x5B
        const val REG_WAKE_UP_DUR     = 0x5C
        const val REG_FREE_FALL       = 0x5D
        const val REG_MD1_CFG         = 0x5E
        const val REG_MD2_CFG         = 0x5F
        const val REG_X_OFS_USR       = 0x73

        const val BANK_A_PEDO_THS = 0x0F
        const val BANK_A_SM_THS   = 0x13
        const val BANK_A_PEDO_DEB = 0x14

        const val WHO_AM_I_VALUE = 0x6A

        const val G = 9.80665
        const val DEG_TO_RAD = Math.PI / 180.0
    }

    protected var ctrl1 = 0x40
    protected var ctrl2 = 0x40
    protected var ctrl3 = 0x44
    protected var ctrl4 = 0
    protected var ctrl6 = 0
    protected var ctrl7 = 0
    protected var ctrl8 = 0
    protected var ctrl10 = 0
    protected var accelFs = 0
    protected var gyroFs = 1

    init {
        sleepMs(35)
        softReset()
        val who = r1(REG_WHO_AM_I)
        if (who != WHO_AM_I_VALUE) {
            throw IOException("LSM6DSL WHO_AM_I: expected 0x6A, got 0x${who.toString(16)}")
        }
        w(REG_CTRL3_C, ctrl3)                     // BDU = 1, IF_INC = 1
        w(REG_CTRL1_XL, ctrl1)                    // 104 Hz, ±2 g
        w(REG_CTRL2_G, ctrl2)                     // 104 Hz, ±250 dps
        sleepMs(80)                               // sensor turn-on
    }

    /** Set SW_RESET, wait for it to self-clear, then wait 35 ms. */
    protected fun softReset() {
        w(REG_CTRL3_C, 0x01)
        val deadline = System.nanoTime() + 100_000_000L
        while ((r1(REG_CTRL3_C) and 0x01) != 0) {
            if (System.nanoTime() > deadline) throw IOException("LSM6DSL soft reset did not complete")
            sleepMs(1)
        }
        sleepMs(35)
    }

    protected fun sleepMs(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    protected fun w(reg: Int, value: Int) = connection.write(reg, byteArrayOf(value.toByte()))

    protected fun r1(reg: Int): Int = connection.read(reg, 1)[0].toInt() and 0xFF

    /** Accelerometer sensitivity in mg/LSB for the current full scale. */
    protected fun accelSens(): Double = 0.061 * (1 shl accelFs)

    /** Gyroscope sensitivity in mdps/LSB for the current full scale. */
    protected fun gyroSens(): Double = 4.375 * (1 shl gyroFs)

    /** Signed little-endian 16-bit value at [offset]. */
    protected fun le16(b: ByteArray, offset: Int): Int =
        (((b[offset + 1].toInt() and 0xFF) shl 8) or (b[offset].toInt() and 0xFF)).toShort().toInt()

    /**
     * Read 3-axis linear acceleration.
     *
     * @return {x, y, z} acceleration in m/s²
     */
    fun accel(): DoubleArray {
        val b = connection.read(REG_OUTX_L_XL, 6)
        val k = accelSens() / 1000.0 * G
        return doubleArrayOf(le16(b, 0) * k, le16(b, 2) * k, le16(b, 4) * k)
    }

    /**
     * Read 3-axis angular rate.
     *
     * @return {x, y, z} angular rate in rad/s
     */
    fun gyro(): DoubleArray {
        val b = connection.read(REG_OUTX_L_G, 6)
        val k = gyroSens() / 1000.0 * DEG_TO_RAD
        return doubleArrayOf(le16(b, 0) * k, le16(b, 2) * k, le16(b, 4) * k)
    }
}
