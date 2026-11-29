package it.uhde.periph.chips.comms

import it.uhde.periph.connection.Connection
import java.io.IOException
import kotlin.math.floor

/**
 * TEA5767 — single-chip FM stereo radio with I²C interface (minimal driver).
 *
 * Tunes to a station, mutes, and seeks the next station. No configuration
 * required beyond the connection.
 *
 * The TEA5767 has no registers: every write sends five control bytes in
 * fixed order and every read returns five status bytes. This driver keeps a
 * 5-byte shadow of the control bytes and always writes all of them. Defaults
 * match the common modules: 32.768 kHz crystal, high-side injection, US/Europe
 * search band, 50 µs de-emphasis, soft mute, high cut control and stereo noise
 * cancelling on.
 *
 * Fixed I²C address: 0x60.
 *
 * @param connection   I²C connection bound to address 0x60 (plain read/write)
 * @param frequencyMhz initial frequency in MHz, 76.0-108.0 (default 100.0)
 * @throws IllegalArgumentException if the frequency is out of range
 */
open class TEA5767Minimal @JvmOverloads constructor(
    protected val connection: Connection,
    frequencyMhz: Double = 100.0
) {
    companion object {
        /** Clock source: 32.768 kHz crystal. */
        const val CLOCK_32K = 0
        /** Clock source: 13 MHz crystal. */
        const val CLOCK_13M = 1
        /** Clock source: 6.5 MHz external clock on XTAL2. */
        const val CLOCK_6M5 = 2

        // Write block bit masks (W1..W5 = index 0..4 of the shadow).
        internal const val MUTE = 0x80     // W1
        internal const val SM = 0x40       // W1
        internal const val SUD = 0x80      // W3
        internal const val SSL_SHIFT = 5   // W3 bits 6:5
        internal const val SSL_MASK = 0x60
        internal const val HLSI = 0x10     // W3
        internal const val MS = 0x08       // W3
        internal const val MR = 0x04       // W3
        internal const val ML = 0x02       // W3
        internal const val SWP1 = 0x01     // W3
        internal const val SWP2 = 0x80     // W4
        internal const val STBY = 0x40     // W4
        internal const val BL = 0x20       // W4
        internal const val XTAL = 0x10     // W4
        internal const val SMUTE = 0x08    // W4
        internal const val HCC = 0x04      // W4
        internal const val SNC = 0x02      // W4
        internal const val SI = 0x01       // W4
        internal const val PLLREF = 0x80   // W5
        internal const val DTC = 0x40      // W5

        // Read block bit masks.
        internal const val RF = 0x80       // R1
        internal const val BLF = 0x40      // R1
        internal const val STEREO = 0x80   // R3

        private const val F_IF_HZ = 225_000L
        private const val FREQ_MIN_MHZ = 76.0
        private const val FREQ_MAX_MHZ = 108.0

        // Datasheet Fig 3: PLL and level ADC are valid 10 ms after a write.
        private const val SETTLE_MS = 10L
        // RF poll after a preset tune: 18 x 5 ms (+ the 10 ms settle = 100 ms).
        private const val TUNE_POLL_MS = 5L
        private const val TUNE_POLLS = 18
        // Search: poll every 10 ms, give up after 10 s.
        private const val SEEK_POLL_MS = 10L
        private const val SEEK_POLLS = 1000

        private fun frefHz(clock: Int): Long = if (clock == CLOCK_32K) 32_768L else 50_000L

        private fun checkFrequency(frequencyMhz: Double) {
            require(frequencyMhz in FREQ_MIN_MHZ..FREQ_MAX_MHZ) { "frequencyMhz must be 76.0-108.0" }
        }

        /** Frequency in MHz → 14-bit PLL word (datasheet formula, round half up). */
        internal fun freqToPll(frequencyMhz: Double, highSide: Boolean, clock: Int): Int {
            // Quantize the input to 1 kHz first so float noise cannot move a rounding edge.
            val fHz = floor(frequencyMhz * 1000 + 0.5).toLong() * 1000
            val fLo = if (highSide) fHz + F_IF_HZ else fHz - F_IF_HZ
            val fref = frefHz(clock)
            val n = Math.floorDiv(8 * fLo + fref, 2 * fref)
            return n.coerceIn(0L, 0x3FFFL).toInt()
        }

        /** PLL word → frequency in MHz, rounded to the nearest 0.05 MHz. */
        internal fun pllToFreq(pll: Int, highSide: Boolean, clock: Int): Double {
            val loX4 = pll * frefHz(clock)
            val fX4 = if (highSide) loX4 - 4 * F_IF_HZ else loX4 + 4 * F_IF_HZ
            return Math.floorDiv(fX4 + 100_000, 200_000L) / 20.0
        }

        internal fun pllOf(r: ByteArray): Int = ((r[0].toInt() and 0x3F) shl 8) or (r[1].toInt() and 0xFF)
    }

    protected val w = IntArray(5)
    protected var clock: Int = CLOCK_32K
    protected var highSide: Boolean = true
    protected var muted: Boolean = false
    protected var freq: Double = frequencyMhz

    init {
        checkFrequency(frequencyMhz)
        val pll = freqToPll(frequencyMhz, true, CLOCK_32K)
        w[0] = (pll shr 8) and 0x3F
        w[1] = pll and 0xFF
        w[2] = (2 shl SSL_SHIFT) or HLSI
        w[3] = XTAL or SMUTE or HCC or SNC
        w[4] = 0x00
        write()
        waitTuned()
    }

    protected fun write() {
        connection.write(ByteArray(5) { w[it].toByte() })
        Thread.sleep(SETTLE_MS)
    }

    protected fun read(): ByteArray = connection.read(5)

    protected fun setPll(pll: Int) {
        w[0] = (w[0] and 0xC0) or ((pll shr 8) and 0x3F)
        w[1] = pll and 0xFF
    }

    protected fun setBit(index: Int, mask: Int, enable: Boolean) {
        w[index] = if (enable) w[index] or mask else w[index] and mask.inv() and 0xFF
    }

    protected fun waitTuned() {
        if (w[3] and STBY != 0) return
        repeat(TUNE_POLLS) {
            if (read()[0].toInt() and RF != 0) return
            Thread.sleep(TUNE_POLL_MS)
        }
    }

    protected fun tune(frequencyMhz: Double) {
        setPll(freqToPll(frequencyMhz, highSide, clock))
        freq = frequencyMhz
        write()
        waitTuned()
    }

    /**
     * Preset-tune to a frequency, blocking until the tuning has settled.
     *
     * @param frequencyMhz target frequency in MHz, 76.0-108.0
     * @throws IllegalArgumentException if the frequency is out of range (nothing written)
     */
    fun setFrequency(frequencyMhz: Double) {
        checkFrequency(frequencyMhz)
        tune(frequencyMhz)
    }

    /**
     * Read the currently tuned frequency from the chip.
     *
     * @return frequency in MHz from the PLL word in R1/R2, rounded to 0.05 MHz
     */
    fun frequency(): Double = pllToFreq(pllOf(read()), highSide, clock)

    /**
     * Mute or unmute the audio output.
     *
     * @param enable true to mute both channels, false to unmute
     */
    fun mute(enable: Boolean) {
        muted = enable
        setBit(0, MUTE, enable)
        write()
    }

    /**
     * Search for the next station, blocking until the search ends. The audio
     * is muted during the search. At the band limit the tuner is re-tuned to
     * the frequency it had before the seek.
     *
     * @param up true to search upward in frequency, false downward
     * @return found frequency in MHz, or null at the band limit
     * @throws IOException if the search does not finish within 10 s
     */
    @JvmOverloads
    fun seek(up: Boolean = true): Double? {
        val f0 = freq
        val start = if (up) f0 + 0.1 else f0 - 0.1
        setPll(freqToPll(start, highSide, clock))
        w[0] = w[0] or SM or MUTE
        setBit(2, SUD, up)
        write()
        var r: ByteArray? = null
        for (i in 0 until SEEK_POLLS) {
            val s = read()
            if (s[0].toInt() and RF != 0) {
                r = s
                break
            }
            Thread.sleep(SEEK_POLL_MS)
        }
        w[0] = w[0] and SM.inv() and 0xFF
        setBit(0, MUTE, muted)
        if (r == null) {
            tune(f0)
            throw IOException("TEA5767 seek timeout")
        }
        val pll = pllOf(r)
        setPll(pll)
        write()
        if (r[0].toInt() and BLF != 0) {
            tune(f0)
            return null
        }
        waitTuned()
        freq = pllToFreq(pll, highSide, clock)
        return freq
    }
}
