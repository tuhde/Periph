package it.uhde.periph.chips.light

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * VCNL4200 long-distance proximity and ambient light sensor (Vishay) — minimal interface.
 *
 * Combines a long-distance proximity sensor (12- or 16-bit output, external
 * 940 nm IRED on the 50–200 mA current sink), a 16-bit ambient-light sensor
 * (0.003–0.024 lx/count) and a white channel. The I²C address is fixed at 0x51;
 * every command code selects a 16-bit register transferred low byte first. The
 * constructor checks ID = 0x1058 (mask 0xF0FF), powers on the ALS (50 ms,
 * 0.024 lx/count) and the PS (16 bit, duty 1/160, 1T, 50 mA) and waits 60 ms
 * for the first ALS result.
 *
 * @param connection I²C register connection bound to the device (0x51)
 * @throws IOException on bus error or an unexpected ID
 */
open class Vcnl4200Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** 7-bit I²C address (fixed). */
        const val DEFAULT_ADDRESS = 0x51

        /** Value of the ID register after [DEVICE_ID_MASK]. */
        const val DEVICE_ID = 0x1058
        /** Mask applied to the ID register before the check (drops the version code). */
        const val DEVICE_ID_MASK = 0xF0FF

        /** Interrupt source: PS dropped below PS_THDL (away). */
        const val SOURCE_PS_AWAY = 0x01
        /** Interrupt source: PS rose above PS_THDH (close). */
        const val SOURCE_PS_CLOSE = 0x02
        /** Interrupt source: ALS above ALS_THDH. */
        const val SOURCE_ALS_HIGH = 0x10
        /** Interrupt source: ALS below ALS_THDL. */
        const val SOURCE_ALS_LOW = 0x20
        /** INT_FLAG bit: the PS entered sunlight protection. */
        const val FLAG_SUNLIGHT_PROTECT = 0x40
        /** INT_FLAG bit: the PS code saturated. */
        const val FLAG_PS_SATURATED = 0x80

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

        /** ALS integration times in ms, indexed by ALS_IT. */
        internal val ALS_IT_MS = intArrayOf(50, 100, 200, 400)
        private val ALS_SENSITIVITY = doubleArrayOf(0.024, 0.012, 0.006, 0.003)
        private val ALS_MAX_RANGE = doubleArrayOf(1573.0, 786.0, 393.0, 197.0)

        /**
         * ALS resolution of an integration time.
         *
         * @param milliseconds 50, 100, 200 or 400
         * @return lx per count (0.024, 0.012, 0.006 or 0.003)
         * @throws IllegalArgumentException for an invalid integration time
         */
        /** VCNL4200 parameters: ALS 50 ms on (reserved high byte 0x01); PS duty 1/160, 1T, on, 16 bit; 50 mA. */
        internal val CHIP = Vcnl4x00Chip(
            "VCNL4200", 0x0D, 0x0E, DEVICE_ID, DEVICE_ID_MASK, 0x0100, 0x0800, 0x0000,
            ALS_IT_MS, ALS_SENSITIVITY, intArrayOf(160, 320, 640, 1280), doubleArrayOf(1.0, 1.5, 2.0, 4.0, 8.0, 9.0),
            0x2000, 60, 30,
            "milliseconds must be 50, 100, 200 or 400", "ratio must be 160, 320, 640 or 1280",
            "t must be 1, 1.5, 2, 4, 8 or 9",
        )

        @JvmStatic
        fun alsSensitivity(milliseconds: Int): Double {
            val i = ALS_IT_MS.indexOf(milliseconds)
            require(i >= 0) { "milliseconds must be 50, 100, 200 or 400" }
            return ALS_SENSITIVITY[i]
        }

        /**
         * Maximum ALS detection range of an integration time.
         *
         * @param milliseconds 50, 100, 200 or 400
         * @return the datasheet range in lx (1573, 786, 393 or 197)
         * @throws IllegalArgumentException for an invalid integration time
         */
        @JvmStatic
        fun alsMaxRange(milliseconds: Int): Double {
            val i = ALS_IT_MS.indexOf(milliseconds)
            require(i >= 0) { "milliseconds must be 50, 100, 200 or 400" }
            return ALS_MAX_RANGE[i]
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

    /**
     * The chip's parameters; read during construction, so overrides return a constant.
     * The VCNL4040 classes, which reuse this driver, override it.
     */
    protected open val chip: Vcnl4x00Chip get() = CHIP

    protected var alsItMs: Int = chip.alsItMs[0]
    protected var psBits: Int = 16

    init {
        val c = chip
        if ((readWord(c.regId) and c.deviceIdMask) != c.deviceId) throw IOException("${c.name}: unexpected device ID")
        writeWord(REG_ALS_CONF, c.defaultAlsConf)
        writeWord(REG_PS_CONF12, c.defaultPsConf12)
        writeWord(REG_PS_CONF3_MS, c.defaultPsConf3Ms)
        sleepMs(c.initWaitMs)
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
    fun readLux(): Double = readWord(REG_ALS_DATA) * chip.sensitivity(alsItMs)
}

/**
 * Per-chip register addresses, value tables and defaults of the VCNL4200 and VCNL4040
 * drivers, which otherwise share [Vcnl4200Minimal] and [Vcnl4x00Full]. Internal.
 */
class Vcnl4x00Chip internal constructor(
    internal val name: String,
    internal val regIntFlag: Int,
    internal val regId: Int,
    internal val deviceId: Int,
    internal val deviceIdMask: Int,
    internal val defaultAlsConf: Int,
    internal val defaultPsConf12: Int,
    internal val defaultPsConf3Ms: Int,
    internal val alsItMs: IntArray,
    internal val alsSensitivity: DoubleArray,
    internal val psDuty: IntArray,
    internal val psIt: DoubleArray,
    internal val psMs: Int,
    internal val initWaitMs: Int,
    internal val triggerWaitMs: Int,
    internal val alsItMessage: String,
    internal val psDutyMessage: String,
    internal val psItMessage: String,
) {
    internal fun sensitivity(milliseconds: Int): Double {
        val i = alsItMs.indexOf(milliseconds)
        require(i >= 0) { alsItMessage }
        return alsSensitivity[i]
    }
}
