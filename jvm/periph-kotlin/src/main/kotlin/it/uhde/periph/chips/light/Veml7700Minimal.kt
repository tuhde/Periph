package it.uhde.periph.chips.light

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * VEML7700 high-accuracy ambient light sensor (Vishay) — minimal interface.
 *
 * A 16-bit ALS channel (0 lx to about 140 000 lx, down to 0.0042 lx per count)
 * plus a 16-bit WHITE channel, gain ×1/8 … ×2, integration time 25–800 ms. The
 * I²C address is fixed at 0x10; every command code selects a 16-bit register
 * transferred low byte first. The chip powers up shut down.
 *
 * Conversion (linear): `resolution = 0.0042 · (800 / itMs) · (2 / gain)` lx per
 * count, `lux = raw · resolution`. The application note's non-linear correction
 * above about 1000 lx is not applied.
 *
 * The constructor checks the ID (low byte 0x81), writes ALS_CONF_0 ← 0x0000
 * (gain ×1, 100 ms, persistence 1, flags off, powered on) and POWER_SAVING ← 0,
 * then waits two integration times (220 ms).
 *
 * @param connection I²C register connection bound to the device (0x10)
 * @throws IOException on bus error or an unexpected ID
 */
open class Veml7700Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** 7-bit I²C address (fixed). */
        const val DEFAULT_ADDRESS = 0x10

        /** Low byte of the ID register (device ID). */
        const val DEVICE_ID = 0x81

        /** Scale for every wait in percent (default 100; tests set 0 to skip the sleeps). */
        @Volatile
        @JvmStatic
        var waitPercent: Int = 100

        internal const val REG_ALS_CONF_0 = 0x00
        internal const val REG_ALS_WH = 0x01
        internal const val REG_ALS_WL = 0x02
        internal const val REG_POWER_SAVING = 0x03
        internal const val REG_ALS = 0x04
        internal const val REG_WHITE = 0x05
        internal const val REG_ALS_INT = 0x06
        internal const val REG_ID = 0x07

        /**
         * Resolution for a gain and integration time.
         *
         * @param gain 0.125, 0.25, 1 or 2
         * @param itMs 25, 50, 100, 200, 400 or 800
         * @return lx per ALS count (0.0042 at ×2 / 800 ms)
         */
        @JvmStatic
        fun resolutionFor(gain: Double, itMs: Int): Double = 0.0042 * (800.0 / itMs) * (2.0 / gain)

        /** Waits [times] integration times plus a 10 % margin for the internal oscillator. */
        internal fun sleepIntegration(itMs: Int, times: Int) {
            val scaled = times.toLong() * (itMs + itMs / 10) * waitPercent / 100
            if (scaled <= 0) return
            try {
                Thread.sleep(scaled)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    protected var gainValue: Double = 1.0
    protected var itMs: Int = 100
    protected var conf: Int = 0x0000

    init {
        if ((readWord(REG_ID) and 0xFF) != DEVICE_ID) throw IOException("VEML7700: unexpected device ID")
        writeWord(REG_ALS_CONF_0, conf)
        writeWord(REG_POWER_SAVING, 0)
        sleepIntegration(itMs, 2)
    }

    protected fun readWord(cmd: Int): Int {
        val buf = connection.read(cmd, 2)
        return (buf[0].toInt() and 0xFF) or ((buf[1].toInt() and 0xFF) shl 8)
    }

    protected fun writeWord(cmd: Int, value: Int) =
        connection.write(cmd, byteArrayOf(value.toByte(), (value shr 8).toByte()))

    /**
     * Read the illuminance.
     *
     * @return illuminance in lux (ALS count × resolution, linear; 0.0672 lx per
     *   count at the defaults, full scale about 4400 lx)
     * @throws IOException on bus error
     */
    fun readLux(): Double = readWord(REG_ALS) * resolutionFor(gainValue, itMs)
}
