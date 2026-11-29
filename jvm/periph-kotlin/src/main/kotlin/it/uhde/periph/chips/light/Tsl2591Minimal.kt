package it.uhde.periph.chips.light

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * TSL2591 very-high-sensitivity ambient light sensor (ams OSRAM) — minimal interface.
 *
 * Channel 0 responds to visible and infrared light, channel 1 to infrared; the
 * two 16-bit integrating ADC counts are combined with the ams DN40 formula into
 * lux (dynamic range about 600 000 000 : 1). The I²C address is fixed at 0x29.
 * Every register access starts with the command byte `0xA0 | register`; both
 * channels are read in one 4-byte block read (`0xB4`) so the pair belongs to one
 * integration. The constructor checks ID = 0x50, selects medium gain (≈ 25×) and
 * 100 ms, enables the ALS and waits for STATUS.AVALID.
 *
 * @param connection I²C register connection bound to the device (0x29)
 * @throws IOException on bus error, an unexpected ID or an AVALID timeout
 */
open class Tsl2591Minimal(protected val connection: RegisterConnection) {

    /** Thrown when a channel count is at or above the full-scale count of the integration time. */
    class SaturatedException(val ch0: Int, val ch1: Int) :
        IOException("TSL2591: channel saturated (ch0=$ch0, ch1=$ch1)")

    companion object {
        /** 7-bit I²C address (fixed). */
        const val DEFAULT_ADDRESS = 0x29

        /** Value of the ID register. */
        const val DEVICE_ID = 0x50

        /** Low gain (1×), CONFIG.AGAIN = 00. */
        const val GAIN_LOW = 0x00
        /** Medium gain (≈ 25×), CONFIG.AGAIN = 01. */
        const val GAIN_MEDIUM = 0x10
        /** High gain (≈ 428×), CONFIG.AGAIN = 10. */
        const val GAIN_HIGH = 0x20
        /** Maximum gain (≈ 9876×), CONFIG.AGAIN = 11. */
        const val GAIN_MAX = 0x30

        /** 100 ms integration (full scale 36863). */
        const val ATIME_100MS = 0
        /** 200 ms integration. */
        const val ATIME_200MS = 1
        /** 300 ms integration. */
        const val ATIME_300MS = 2
        /** 400 ms integration. */
        const val ATIME_400MS = 3
        /** 500 ms integration. */
        const val ATIME_500MS = 4
        /** 600 ms integration. */
        const val ATIME_600MS = 5

        /** Scale for every wait in percent (default 100; tests set 0 to skip the sleeps). */
        @Volatile
        @JvmStatic
        var waitPercent: Int = 100

        internal const val CMD = 0xA0
        internal const val REG_ENABLE = 0x00
        internal const val REG_CONFIG = 0x01
        internal const val REG_ID = 0x12
        internal const val REG_STATUS = 0x13
        internal const val REG_C0DATAL = 0x14
        internal const val ENABLE_PON = 0x01
        internal const val ENABLE_AEN = 0x02
        internal const val STATUS_AVALID = 0x01
        internal const val POLL_MS = 5

        // Nominal gain factors of the ams formula, indexed by AGAIN (gain shr 4).
        private val GAIN_FACTOR = doubleArrayOf(1.0, 25.0, 428.0, 9876.0)
        // Glass attenuation × device factor of the ams DN40 formula.
        private const val LUX_DF = 408.0

        internal fun validGain(gain: Int): Boolean =
            gain == GAIN_LOW || gain == GAIN_MEDIUM || gain == GAIN_HIGH || gain == GAIN_MAX

        /**
         * Full-scale ADC count of an integration time.
         *
         * @param atime [ATIME_100MS] … [ATIME_600MS]
         * @return 36863 for 100 ms, 65535 for 200 ms and longer
         */
        @JvmStatic
        fun saturationCount(atime: Int): Int = if (atime == ATIME_100MS) 36863 else 65535

        /**
         * Convert raw counts into lux with the ams DN40 formula: `cpl = atime_ms × again / 408`,
         * `lux = (ch0 − ch1)(1 − ch1/ch0) / cpl` with the nominal gain factors 1 / 25 / 428 / 9876.
         *
         * @param ch0 channel 0 count (visible + IR)
         * @param ch1 channel 1 count (IR)
         * @param gain [GAIN_LOW] … [GAIN_MAX]
         * @param atime [ATIME_100MS] … [ATIME_600MS]
         * @return lux; 0 for ch0 = 0
         * @throws IllegalArgumentException for an invalid gain or atime
         */
        @JvmStatic
        fun calculateLux(ch0: Int, ch1: Int, gain: Int, atime: Int): Double {
            require(validGain(gain)) { "gain must be GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH or GAIN_MAX" }
            require(atime in 0..ATIME_600MS) { "atime must be 0-5" }
            if (ch0 <= 0) return 0.0
            val c0 = ch0.toDouble()
            val c1 = ch1.toDouble()
            val cpl = ((atime + 1) * 100.0 * GAIN_FACTOR[gain shr 4]) / LUX_DF
            return ((c0 - c1) * (1.0 - c1 / c0)) / cpl
        }

        internal fun sleepMs(ms: Int) {
            val scaled = ms.toLong() * waitPercent / 100
            if (scaled <= 0) return
            try {
                Thread.sleep(scaled)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    protected var curGain: Int = GAIN_MEDIUM
    protected var curATime: Int = ATIME_100MS
    protected var enableBits: Int = ENABLE_PON or ENABLE_AEN

    init {
        if (readByte(REG_ID) != DEVICE_ID) throw IOException("TSL2591: unexpected device ID")
        applyDefaults()
    }

    protected fun readByte(reg: Int): Int = connection.read(CMD or reg, 1)[0].toInt() and 0xFF

    protected fun writeByte(reg: Int, value: Int) = connection.write(CMD or reg, byteArrayOf(value.toByte()))

    protected fun applyDefaults() {
        curGain = GAIN_MEDIUM
        curATime = ATIME_100MS
        enableBits = ENABLE_PON or ENABLE_AEN
        writeByte(REG_CONFIG, curGain or curATime)
        writeByte(REG_ENABLE, enableBits)
        waitValid()
    }

    protected fun waitValid() {
        val timeoutMs = (curATime + 1) * 110 + 10
        repeat(timeoutMs / POLL_MS + 1) {
            if (readByte(REG_STATUS) and STATUS_AVALID != 0) return
            sleepMs(POLL_MS)
        }
        throw IOException("TSL2591: timeout waiting for AVALID")
    }

    protected fun readChannels(): Pair<Int, Int> {
        waitValid()
        val b = connection.read(CMD or REG_C0DATAL, 4)
        return Pair((b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8),
            (b[2].toInt() and 0xFF) or ((b[3].toInt() and 0xFF) shl 8))
    }

    protected fun luxFrom(ch0: Int, ch1: Int): Double {
        val limit = saturationCount(curATime)
        if (ch0 >= limit || ch1 >= limit) throw SaturatedException(ch0, ch1)
        return calculateLux(ch0, ch1, curGain, curATime)
    }

    /**
     * Read the illuminance: waits for AVALID, block-reads both channels and applies the ams formula.
     *
     * @return lux; 0 when channel 0 reads 0
     * @throws SaturatedException if a channel is at or above 36863 (100 ms) / 65535 (200 ms and longer)
     * @throws IOException on bus error or an AVALID timeout
     */
    fun read(): Double {
        val (ch0, ch1) = readChannels()
        return luxFrom(ch0, ch1)
    }
}
