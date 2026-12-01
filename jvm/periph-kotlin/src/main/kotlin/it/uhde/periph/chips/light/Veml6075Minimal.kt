package it.uhde.periph.chips.light

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * VEML6075 UVA and UVB light sensor (Vishay) — minimal interface.
 *
 * Measures UVA (peak 365 nm) and UVB (peak 330 nm) as 16-bit counts plus two
 * compensation channels (UVcomp1 visible, UVcomp2 infrared) used to subtract the
 * visible/IR contribution from the UV index. The I²C address is fixed at 0x10;
 * every command code selects a 16-bit register transferred low byte first. There
 * is no interrupt output.
 *
 * UV index (Vishay application note 84339):
 * `uvaComp = uva − a·uvcomp1 − b·uvcomp2`, `uvbComp = uvb − c·uvcomp1 − d·uvcomp2`,
 * `uvIndex = (uvaComp·uvaResponse + uvbComp·uvbResponse) / 2`. The default
 * coefficients (a 2.22, b 1.33, c 2.95, d 1.74, uvaResponse 0.001461,
 * uvbResponse 0.002591) apply to the open-air sensor at 100 ms and the normal
 * dynamic setting; the responses are scaled by 100 / integration time. The
 * high-dynamic setting is not compensated.
 *
 * The constructor checks ID & 0x0FFF = 0x0026, writes UV_CONF ← 0x0010 (100 ms,
 * normal dynamic, continuous, powered on) and waits 110 ms for the first
 * measurement.
 *
 * @param connection I²C register connection bound to the device (0x10)
 * @throws IOException on bus error or an unexpected ID
 */
open class Veml6075Minimal(protected val connection: RegisterConnection) {

    /**
     * Result of [read].
     *
     * @property uva raw UVA counts (0–65535)
     * @property uvb raw UVB counts (0–65535)
     * @property uvIndex compensated, dimensionless UV index
     */
    data class Reading(val uva: Int, val uvb: Int, val uvIndex: Double)

    /**
     * The four raw data channels in counts.
     *
     * @property uva UVA_DATA (peak 365 nm)
     * @property uvb UVB_DATA (peak 330 nm)
     * @property uvcomp1 UVCOMP1_DATA, visible response
     * @property uvcomp2 UVCOMP2_DATA, infrared response
     */
    data class Channels(val uva: Int, val uvb: Int, val uvcomp1: Int, val uvcomp2: Int)

    companion object {
        /** 7-bit I²C address (fixed). */
        const val DEFAULT_ADDRESS = 0x10

        /** Value of the ID register under [DEVICE_ID_MASK]. */
        const val DEVICE_ID = 0x0026

        /** Mask applied to the ID register before the comparison. */
        const val DEVICE_ID_MASK = 0x0FFF

        /** Scale for every wait in percent (default 100; tests set 0 to skip the sleeps). */
        @Volatile
        @JvmStatic
        var waitPercent: Int = 100

        internal const val REG_UV_CONF = 0x00
        internal const val REG_UVA_DATA = 0x07
        internal const val REG_UVB_DATA = 0x09
        internal const val REG_UVCOMP1_DATA = 0x0A
        internal const val REG_UVCOMP2_DATA = 0x0B
        internal const val REG_ID = 0x0C
        private const val DEFAULT_UV_CONF = 0x0010
        private const val RESPONSE_IT_MS = 100.0

        /** Waits one integration time plus a 10 % margin for the internal oscillator. */
        internal fun sleepMeasurement(itMs: Int) {
            val scaled = (itMs + itMs / 10).toLong() * waitPercent / 100
            if (scaled <= 0) return
            try {
                Thread.sleep(scaled)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    protected var itMs: Int = 100
    protected var a: Double = 2.22
    protected var b: Double = 1.33
    protected var c: Double = 2.95
    protected var d: Double = 1.74
    protected var uvaResponse: Double = 0.001461
    protected var uvbResponse: Double = 0.002591

    init {
        if ((readWord(REG_ID) and DEVICE_ID_MASK) != DEVICE_ID) throw IOException("VEML6075: unexpected device ID")
        writeWord(REG_UV_CONF, DEFAULT_UV_CONF)
        sleepMeasurement(itMs)
    }

    protected fun readWord(cmd: Int): Int {
        val buf = connection.read(cmd, 2)
        return (buf[0].toInt() and 0xFF) or ((buf[1].toInt() and 0xFF) shl 8)
    }

    protected fun writeWord(cmd: Int, value: Int) =
        connection.write(cmd, byteArrayOf(value.toByte(), (value shr 8).toByte()))

    protected fun readChannels(): Channels =
        Channels(readWord(REG_UVA_DATA), readWord(REG_UVB_DATA), readWord(REG_UVCOMP1_DATA), readWord(REG_UVCOMP2_DATA))

    protected fun uvIndex(ch: Channels): Double {
        val scale = RESPONSE_IT_MS / itMs
        val uvaComp = ch.uva - a * ch.uvcomp1 - b * ch.uvcomp2
        val uvbComp = ch.uvb - c * ch.uvcomp1 - d * ch.uvcomp2
        return (uvaComp * uvaResponse * scale + uvbComp * uvbResponse * scale) / 2
    }

    /**
     * Read UVA, UVB and the compensated UV index.
     *
     * @return raw UVA/UVB counts and the dimensionless UV index
     * @throws IOException on bus error
     */
    fun read(): Reading {
        val ch = readChannels()
        return Reading(ch.uva, ch.uvb, uvIndex(ch))
    }
}
