package it.uhde.periph.chips.magnetometer

import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/** AK8975 error: wrong WIA, a measurement timeout, HOFL or DERR. */
class AK8975Exception(message: String) : IOException(message)

/**
 * AK8975 3-axis magnetometer (Asahi Kasei Microdevices) — minimal interface: the magnetic field
 * in µT with one call.
 *
 * Hall-sensor electronic compass: 13-bit output (0.3 µT/LSB typical, ±1229 µT) in a 16-bit
 * two's-complement register, single-measurement mode (7.3 ms typical, 9 ms maximum). I²C
 * addresses `0x0C`–`0x0F` (CAD1/CAD0; the CSB pin must be tied to VID).
 *
 * [init] checks WIA (`0x48`) and reads the sensitivity-adjustment values ASAX/Y/Z through the
 * fuse-ROM access mode, then returns the chip to power-down. Every [readField] starts a single
 * measurement (the chip returns to power-down by itself). The constructor does no bus access.
 *
 * @param connection register connection (one register-address byte) bound to 0x0C–0x0F
 */
open class AK8975Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** Default 7-bit I²C address (CAD1 = CAD0 = 0). */
        const val I2C_ADDR = 0x0C

        internal const val REG_WIA = 0x00
        internal const val REG_INFO = 0x01
        internal const val REG_ST1 = 0x02
        internal const val REG_HXL = 0x03
        internal const val REG_ST2 = 0x09
        internal const val REG_CNTL = 0x0A
        internal const val REG_ASTC = 0x0C
        internal const val REG_I2CDIS = 0x0F
        internal const val REG_ASAX = 0x10

        internal const val WIA_VALUE = 0x48
        internal const val MODE_POWER_DOWN = 0x00
        internal const val MODE_SINGLE = 0x01
        internal const val MODE_SELF_TEST = 0x08
        internal const val MODE_FUSE_ROM = 0x0F
        internal const val ASTC_SELF = 0x40
        internal const val I2CDIS_KEY = 0x1B
        internal const val ST1_DRDY = 0x01
        internal const val ST2_HOFL = 0x08
        internal const val ST2_DERR = 0x04

        internal const val UT_PER_COUNT = 0.3
        internal const val TIMEOUT_MS = 20L
    }

    internal val asa = intArrayOf(128, 128, 128)
    internal var elapsedMs = 0L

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

    internal fun sleep(ms: Long) {
        elapsedMs += ms
        sleeper(ms)
    }

    internal fun write(reg: Int, value: Int) = connection.write(reg, byteArrayOf(value.toByte()))

    internal fun readByte(reg: Int): Int = connection.read(reg, 1)[0].toInt() and 0xFF

    /**
     * Checks WIA and reads ASAX/Y/Z through the fuse-ROM access mode, then returns to power-down.
     *
     * @throws AK8975Exception if WIA is not 0x48
     */
    @Synchronized
    open fun init() {
        if (readByte(REG_WIA) != WIA_VALUE) throw AK8975Exception("AK8975 not found (WIA != 0x48)")
        write(REG_CNTL, MODE_POWER_DOWN)
        sleep(1)
        write(REG_CNTL, MODE_FUSE_ROM)
        sleep(1)
        val a = connection.read(REG_ASAX, 3)
        for (i in 0..2) asa[i] = a[i].toInt() and 0xFF
        write(REG_CNTL, MODE_POWER_DOWN)
        sleep(1)
    }

    internal fun adjust(raw: Int, axis: Int): Double = raw * ((asa[axis] - 128) * 0.5 / 128.0 + 1.0)

    internal fun field(raw: IntArray): DoubleArray =
        doubleArrayOf(adjust(raw[0], 0) * UT_PER_COUNT, adjust(raw[1], 1) * UT_PER_COUNT, adjust(raw[2], 2) * UT_PER_COUNT)

    internal fun waitDrdy() {
        var waited = 0L
        while (true) {
            if (readByte(REG_ST1) and ST1_DRDY != 0) return
            if (waited >= TIMEOUT_MS) throw AK8975Exception("AK8975 measurement timeout")
            sleep(1)
            waited++
        }
    }

    internal fun readData(): IntArray {
        val d = connection.read(REG_HXL, 7)
        val st2 = d[6].toInt() and 0xFF
        if (st2 and (ST2_HOFL or ST2_DERR) != 0) throw AK8975Exception("AK8975 data invalid (ST2 = 0x%02X)".format(st2))
        return IntArray(3) { Register.toSigned((d[2 * it].toInt() and 0xFF) or ((d[2 * it + 1].toInt() and 0xFF) shl 8), 16) }
    }

    internal fun measureRaw(mode: Int): IntArray {
        write(REG_CNTL, mode)
        waitDrdy()
        return readData()
    }

    /**
     * Measures the magnetic field (single measurement).
     *
     * @return {x, y, z} in µT, sensitivity-adjusted
     * @throws AK8975Exception on a timeout (20 ms), HOFL (overflow) or DERR (read error)
     */
    @Synchronized
    open fun readField(): DoubleArray = field(measureRaw(MODE_SINGLE))
}
