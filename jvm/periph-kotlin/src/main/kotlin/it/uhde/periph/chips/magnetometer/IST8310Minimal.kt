package it.uhde.periph.chips.magnetometer

import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/** IST8310 error: wrong WAI or a measurement timeout. */
class IST8310Exception(message: String) : IOException(message)

/**
 * IST8310 3-axis AMR magnetometer (iSentek) — minimal interface: the magnetic field in µT with
 * one call.
 *
 * 16-bit output at 3.3 LSB/µT (0.3 µT/LSB), ±1600 µT on X/Y and ±2500 µT on Z, on-chip
 * set/reset, 1–200 Hz output data rate. I²C addresses `0x0C`–`0x0F` (CAD0/CAD1; floating pins
 * give `0x0E`). The register map comes from open-source drivers (the public datasheet has none)
 * and is unverified on hardware.
 *
 * [init] checks WAI (`0x10`) and applies 16-sample averaging (`AVGCNTL = 0x24`) and the normal
 * pulse duration (`PDCNTL = 0xC0`). Every [readField] starts a single measurement. The
 * constructor does no bus access.
 *
 * @param connection register connection (one register-address byte) bound to 0x0C–0x0F
 */
open class IST8310Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** Default 7-bit I²C address (CAD0/CAD1 floating). */
        const val I2C_ADDR = 0x0E

        internal const val REG_WAI = 0x00
        internal const val REG_STAT1 = 0x02
        internal const val REG_DATAX_L = 0x03
        internal const val REG_CNTL1 = 0x0A
        internal const val REG_CNTL2 = 0x0B
        internal const val REG_AVGCNTL = 0x41
        internal const val REG_PDCNTL = 0x42

        internal const val WAI_VALUE = 0x10
        internal const val CNTL1_SINGLE = 0x01
        internal const val CNTL2_SRST = 0x01
        internal const val AVGCNTL_DEFAULT = 0x24
        internal const val PDCNTL_NORMAL = 0xC0
        internal const val STAT1_DRDY = 0x01
        internal const val STAT1_DOR = 0x02

        internal const val LSB_PER_UT = 3.3
        internal const val TIMEOUT_MS = 50L
        internal const val RESET_MS = 50L

        internal fun toUt(raw: IntArray): DoubleArray =
            doubleArrayOf(raw[0] / LSB_PER_UT, raw[1] / LSB_PER_UT, raw[2] / LSB_PER_UT)
    }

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

    internal fun applyDefaults() {
        write(REG_AVGCNTL, AVGCNTL_DEFAULT)
        write(REG_PDCNTL, PDCNTL_NORMAL)
    }

    /**
     * Checks WAI and applies the AVGCNTL / PDCNTL defaults.
     *
     * @throws IST8310Exception if WAI is not 0x10
     */
    @Synchronized
    open fun init() {
        if (readByte(REG_WAI) != WAI_VALUE) throw IST8310Exception("IST8310 not found (WAI != 0x10)")
        applyDefaults()
    }

    internal fun measureRaw(): IntArray {
        write(REG_CNTL1, CNTL1_SINGLE)
        var waited = 0L
        while (readByte(REG_STAT1) and STAT1_DRDY == 0) {
            if (waited >= TIMEOUT_MS) throw IST8310Exception("IST8310 measurement timeout")
            sleep(1)
            waited++
        }
        val d = connection.read(REG_DATAX_L, 6)
        return IntArray(3) { Register.toSigned((d[2 * it].toInt() and 0xFF) or ((d[2 * it + 1].toInt() and 0xFF) shl 8), 16) }
    }

    /**
     * Measures the magnetic field (single measurement).
     *
     * @return {x, y, z} in µT
     * @throws IST8310Exception if DRDY is not set within 50 ms
     */
    @Synchronized
    open fun readField(): DoubleArray = toUt(measureRaw())
}
