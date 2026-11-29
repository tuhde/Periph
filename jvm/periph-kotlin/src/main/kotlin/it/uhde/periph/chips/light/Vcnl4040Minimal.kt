package it.uhde.periph.chips.light

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * VCNL4040 proximity sensor with ambient light sensor (Vishay) — minimal interface.
 *
 * Combines a proximity sensor (12- or 16-bit output, internal 940 nm IRED at
 * 50–200 mA), a 16-bit ambient-light sensor (0.0125–0.1 lx/count) and a white
 * channel. The I²C address is fixed at 0x60; every command code selects a
 * 16-bit register transferred low byte first. The constructor checks
 * ID = 0x0186, powers on the ALS (80 ms, 0.1 lx/count) and the PS (16 bit, duty
 * 1/160, 1T, 50 mA, white channel off) and waits 100 ms for the first ALS result.
 *
 * @param connection I²C register connection bound to the device (0x60)
 * @throws IOException on bus error or an unexpected ID
 */
open class Vcnl4040Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** 7-bit I²C address (fixed). */
        const val DEFAULT_ADDRESS = 0x60

        /** Value of the ID register. */
        const val DEVICE_ID = 0x0186

        /** Interrupt source: PS dropped below PS_THDL (away). */
        const val SOURCE_PS_AWAY = 0x01
        /** Interrupt source: PS rose above PS_THDH (close). */
        const val SOURCE_PS_CLOSE = 0x02
        /** Interrupt source: ALS above ALS_THDH. */
        const val SOURCE_ALS_HIGH = 0x10
        /** Interrupt source: ALS below ALS_THDL. */
        const val SOURCE_ALS_LOW = 0x20
        /** INT_FLAG bit: the PS entered protection mode. */
        const val FLAG_PROTECTION = 0x40

        /** Scale for every wait in percent (default 100; tests set 0 to skip the sleeps). */
        @Volatile
        @JvmStatic
        var waitPercent: Int = 100

        internal const val REG_ALS_CONF = 0x00
        internal const val REG_ALS_THDH = 0x01
        internal const val REG_ALS_THDL = 0x02
        internal const val REG_PS_CONF12 = 0x03
        internal const val REG_PS_CONF3_MS = 0x04
        internal const val REG_PS_CANC = 0x05
        internal const val REG_PS_THDL = 0x06
        internal const val REG_PS_THDH = 0x07
        internal const val REG_PS_DATA = 0x08
        internal const val REG_ALS_DATA = 0x09
        internal const val REG_WHITE_DATA = 0x0A
        internal const val REG_INT_FLAG = 0x0B
        internal const val REG_ID = 0x0C
        private const val DEFAULT_ALS_CONF = 0x0000
        private const val DEFAULT_PS_CONF12 = 0x0880
        private const val DEFAULT_PS_CONF3_MS = 0x8000
        private const val INIT_WAIT_MS = 100

        /** ALS integration times in ms, indexed by ALS_IT. */
        internal val ALS_IT_MS = intArrayOf(80, 160, 320, 640)
        private val ALS_SENSITIVITY = doubleArrayOf(0.1, 0.05, 0.025, 0.0125)

        /**
         * ALS resolution of an integration time.
         *
         * @param milliseconds 80, 160, 320 or 640
         * @return lx per count (0.1, 0.05, 0.025 or 0.0125)
         * @throws IllegalArgumentException for an invalid integration time
         */
        @JvmStatic
        fun alsSensitivity(milliseconds: Int): Double {
            val i = ALS_IT_MS.indexOf(milliseconds)
            require(i >= 0) { "milliseconds must be 80, 160, 320 or 640" }
            return ALS_SENSITIVITY[i]
        }

        /**
         * Maximum ALS detection range of an integration time.
         *
         * @param milliseconds 80, 160, 320 or 640
         * @return 65535 counts × the sensitivity, in lx (6553.5 … 819.2)
         * @throws IllegalArgumentException for an invalid integration time
         */
        @JvmStatic
        fun alsMaxRange(milliseconds: Int): Double = 65535 * alsSensitivity(milliseconds)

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

    protected var alsItMs: Int = 80
    protected var psBits: Int = 16

    init {
        if (readWord(REG_ID) != DEVICE_ID) throw IOException("VCNL4040: unexpected device ID")
        writeWord(REG_ALS_CONF, DEFAULT_ALS_CONF)
        writeWord(REG_PS_CONF12, DEFAULT_PS_CONF12)
        writeWord(REG_PS_CONF3_MS, DEFAULT_PS_CONF3_MS)
        sleepMs(INIT_WAIT_MS)
    }

    protected fun readWord(cmd: Int): Int {
        val b = connection.read(cmd, 2)
        return (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8)
    }

    protected fun writeWord(cmd: Int, value: Int) =
        connection.write(cmd, byteArrayOf(value.toByte(), (value shr 8).toByte()))

    /**
     * Read the proximity output.
     *
     * @return PS_DATA counts (0–65535, 0–4095 at 12 bit); larger = closer
     * @throws IOException on bus error
     */
    fun readProximity(): Int = readWord(REG_PS_DATA)

    /**
     * Read the ambient light.
     *
     * @return ALS_DATA × the sensitivity of the current integration time, in lx
     * @throws IOException on bus error
     */
    fun readLux(): Double = readWord(REG_ALS_DATA) * alsSensitivity(alsItMs)
}
