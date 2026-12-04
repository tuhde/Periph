package it.uhde.periph.chips.magnetometer

import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/** MAG3110 error: wrong WHO_AM_I or a timeout. */
class MAG3110Exception(message: String) : IOException(message)

/**
 * MAG3110 3-axis magnetometer (Freescale / NXP Xtrinsic) — minimal interface: the magnetic field
 * in µT with one call.
 *
 * ±1000 µT full scale, 16-bit signed output at 0.10 µT/LSB, 80 Hz … 0.08 Hz output data rate with
 * 16–128× oversampling, user offset registers, an 8-bit die temperature and a data-ready output
 * (INT1, active high). I²C address `0x0E` (the FXMS3110CD variant uses `0x0F`).
 *
 * [init] checks WHO_AM_I (`0xC4`), enables the automatic magnetic sensor resets
 * (`CTRL_REG2 = 0x80`) and starts continuous measurements at 80 Hz with OSR 16
 * (`CTRL_REG1 = 0x01`); user offsets are applied (RAW = 0, offsets 0). The constructor does no
 * bus access.
 *
 * @param connection register connection (one register-address byte) bound to 0x0E
 */
open class MAG3110Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** Default 7-bit I²C address (the FXMS3110CD variant uses 0x0F). */
        const val I2C_ADDR = 0x0E

        internal const val REG_DR_STATUS = 0x00
        internal const val REG_OUT_X_MSB = 0x01
        internal const val REG_WHO_AM_I = 0x07
        internal const val REG_OFF_X_MSB = 0x09
        internal const val REG_DIE_TEMP = 0x0F
        internal const val REG_CTRL_REG1 = 0x10
        internal const val REG_CTRL_REG2 = 0x11

        internal const val WHO_AM_I_VALUE = 0xC4
        internal const val CTRL1_AC = 0x01
        internal const val CTRL1_TM = 0x02
        internal const val CTRL1_FR = 0x04
        internal const val CTRL1_DEFAULT = 0x01
        internal const val CTRL2_AUTO_MRST_EN = 0x80
        internal const val CTRL2_RAW = 0x20
        internal const val CTRL2_MAG_RST = 0x10
        internal const val DR_ZYXDR = 0x08

        internal const val UT_PER_COUNT = 0.1
        internal const val TIMEOUT_MS = 100L

        internal fun toUt(raw: IntArray): DoubleArray =
            doubleArrayOf(raw[0] * UT_PER_COUNT, raw[1] * UT_PER_COUNT, raw[2] * UT_PER_COUNT)
    }

    internal var fast = false
    internal var rawMode = false
    internal var timeoutMs = TIMEOUT_MS

    /** Waits the given milliseconds (replaceable in tests). */
    internal var sleeper: (Long) -> Unit = { ms ->
        if (ms > 0) {
            try {
                Thread.sleep(ms)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("interrupted", e)
            }
        }
    }

    internal fun write(reg: Int, value: Int) = connection.write(reg, byteArrayOf(value.toByte()))

    internal fun readByte(reg: Int): Int = connection.read(reg, 1)[0].toInt() and 0xFF

    /**
     * Checks WHO_AM_I, writes CTRL_REG2 = 0x80 and, through STANDBY, CTRL_REG1 = 0x01.
     *
     * @throws MAG3110Exception if WHO_AM_I is not 0xC4
     */
    @Synchronized
    open fun init() {
        if (readByte(REG_WHO_AM_I) != WHO_AM_I_VALUE) throw MAG3110Exception("MAG3110 not found (WHO_AM_I != 0xC4)")
        write(REG_CTRL_REG2, CTRL2_AUTO_MRST_EN)
        write(REG_CTRL_REG1, readByte(REG_CTRL_REG1) and CTRL1_AC.inv())
        fast = false
        rawMode = false
        timeoutMs = TIMEOUT_MS
        write(REG_CTRL_REG1, CTRL1_DEFAULT)
    }

    internal fun waitReady() {
        var waited = 0L
        while (readByte(REG_DR_STATUS) and DR_ZYXDR == 0) {
            if (waited >= timeoutMs) throw MAG3110Exception("MAG3110 data-ready timeout")
            sleeper(1)
            waited++
        }
    }

    /** Burst-reads the data registers from OUT_X_MSB (clears ZYXDR). */
    internal fun readData(): IntArray {
        if (fast) {
            val d = connection.read(REG_OUT_X_MSB, 3)
            return IntArray(3) { d[it].toInt() * 256 }
        }
        val d = connection.read(REG_OUT_X_MSB, 6)
        return IntArray(3) { Register.toSigned(((d[2 * it].toInt() and 0xFF) shl 8) or (d[2 * it + 1].toInt() and 0xFF), 16) }
    }

    /**
     * Waits for new data and returns the signed counts (0.10 µT each).
     *
     * @return {x, y, z} counts
     * @throws MAG3110Exception if ZYXDR is not set within the timeout (100 ms at 80 Hz)
     */
    @Synchronized
    open fun readRaw(): IntArray {
        waitReady()
        return readData()
    }

    /**
     * Waits for new data and returns the magnetic field.
     *
     * @return {x, y, z} in µT
     * @throws MAG3110Exception if ZYXDR is not set within the timeout (100 ms at 80 Hz)
     */
    @Synchronized
    open fun readField(): DoubleArray = toUt(readRaw())
}
