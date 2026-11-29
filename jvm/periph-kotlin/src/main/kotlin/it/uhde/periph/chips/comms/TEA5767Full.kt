package it.uhde.periph.chips.comms

import it.uhde.periph.connection.Connection

/**
 * TEA5767 — full driver. Extends [TEA5767Minimal] with band, clock, injection
 * and audio-processing configuration, standby, the software ports, and status
 * readout.
 *
 * @param connection   I²C connection bound to address 0x60 (plain read/write)
 * @param frequencyMhz initial frequency in MHz, 76.0-108.0 (default 100.0)
 */
class TEA5767Full @JvmOverloads constructor(
    connection: Connection,
    frequencyMhz: Double = 100.0
) : TEA5767Minimal(connection, frequencyMhz) {

    /**
     * Decoded status from one 5-byte read.
     *
     * @property frequencyMhz tuned frequency in MHz, rounded to 0.05 MHz
     * @property ready        RF: the last preset or search has completed
     * @property bandLimit    BLF: a search ran into the band limit
     * @property stereo       STEREO: stereo reception
     * @property signalLevel  level ADC, 0-15
     * @property ifCounter    raw IF counter, 0-127
     */
    data class Status(
        val frequencyMhz: Double,
        val ready: Boolean,
        val bandLimit: Boolean,
        val stereo: Boolean,
        val signalLevel: Int,
        val ifCounter: Int
    )

    companion object {
        /** Search band limits 87.5-108 MHz (US/Europe). */
        const val BAND_US_EUROPE = 0
        /** Search band limits 76-91 MHz (Japan). */
        const val BAND_JAPAN = 1

        // Kotlin does not expose a superclass companion object's members through
        // the subclass name, so these are re-declared here for callers using
        // TEA5767Full.CLOCK_* (Java/Groovy inherit the static fields directly).
        /** Clock source: 32.768 kHz crystal. */
        const val CLOCK_32K = TEA5767Minimal.CLOCK_32K
        /** Clock source: 13 MHz crystal. */
        const val CLOCK_13M = TEA5767Minimal.CLOCK_13M
        /** Clock source: 6.5 MHz external clock on XTAL2. */
        const val CLOCK_6M5 = TEA5767Minimal.CLOCK_6M5

        /** De-emphasis time constant 50 µs (Europe and most of the world). */
        const val DE_EMPHASIS_50US = 0
        /** De-emphasis time constant 75 µs (US). */
        const val DE_EMPHASIS_75US = 1

        /** Search stop level low (level ADC = 5). */
        const val SSL_LOW = 1
        /** Search stop level mid (level ADC = 7). */
        const val SSL_MID = 2
        /** Search stop level high (level ADC = 10). */
        const val SSL_HIGH = 3
    }

    /**
     * Change tuner-level settings and re-tune to the current frequency. The
     * PLL word is recomputed because clock and injection side change its meaning.
     *
     * @param band              BAND_US_EUROPE (87.5-108 MHz) or BAND_JAPAN (76-91 MHz); bounds the search only
     * @param clock             CLOCK_32K, CLOCK_13M or CLOCK_6M5
     * @param highSideInjection true for high-side, false for low-side LO injection
     * @param deEmphasis        DE_EMPHASIS_50US or DE_EMPHASIS_75US
     * @param searchStopLevel   SSL_LOW, SSL_MID or SSL_HIGH
     * @throws IllegalArgumentException if a constant is out of range (nothing changed)
     */
    fun configure(band: Int, clock: Int, highSideInjection: Boolean, deEmphasis: Int, searchStopLevel: Int) {
        require(band in 0..1 && clock in 0..2 && deEmphasis in 0..1 && searchStopLevel in 1..3) {
            "configure: constant out of range"
        }
        this.clock = clock
        this.highSide = highSideInjection
        setBit(3, BL, band == BAND_JAPAN)
        setBit(3, XTAL, clock == CLOCK_32K)
        setBit(4, PLLREF, clock == CLOCK_6M5)
        setBit(2, HLSI, highSideInjection)
        setBit(4, DTC, deEmphasis == DE_EMPHASIS_75US)
        w[2] = (w[2] and SSL_MASK.inv() and 0xFF) or (searchStopLevel shl SSL_SHIFT)
        tune(freq)
    }

    private fun setAndWrite(index: Int, mask: Int, enable: Boolean) {
        setBit(index, mask, enable)
        write()
    }

    /** Force mono (true) or allow stereo (false). */
    fun setMono(enable: Boolean) = setAndWrite(2, MS, enable)

    /**
     * Mute the left and/or right channel; a muted channel forces mono.
     *
     * @param left  true to mute the left channel
     * @param right true to mute the right channel
     */
    fun setChannelMute(left: Boolean, right: Boolean) {
        setBit(2, ML, left)
        setBit(2, MR, right)
        write()
    }

    /** Enable or disable soft mute (attenuation at low RF level). */
    fun setSoftMute(enable: Boolean) = setAndWrite(3, SMUTE, enable)

    /** Enable or disable high cut control (signal-dependent audio bandwidth). */
    fun setHighCutControl(enable: Boolean) = setAndWrite(3, HCC, enable)

    /** Enable or disable stereo noise cancelling (signal-dependent blend). */
    fun setStereoNoiseCancel(enable: Boolean) = setAndWrite(3, SNC, enable)

    /**
     * Enter (true) or leave (false) standby. Leaving standby blocks until the
     * tuning has settled.
     */
    fun standby(enable: Boolean) {
        setAndWrite(3, STBY, enable)
        if (!enable) waitTuned()
    }

    /**
     * Drive one of the open-collector software ports.
     *
     * @param port 1 (SWPORT1) or 2 (SWPORT2)
     * @param high true releases the pin (HIGH), false pulls it LOW
     * @throws IllegalArgumentException if port is not 1 or 2 (nothing written)
     */
    fun setPort(port: Int, high: Boolean) {
        when (port) {
            1 -> setAndWrite(2, SWP1, high)
            2 -> setAndWrite(3, SWP2, high)
            else -> throw IllegalArgumentException("port must be 1 or 2")
        }
    }

    /** Route the ready flag to pin SWPORT1 (true) instead of software port 1. */
    fun setSearchIndicator(enable: Boolean) = setAndWrite(3, SI, enable)

    /** @return true if the last preset or search has completed (RF) */
    fun isReady(): Boolean = read()[0].toInt() and RF != 0

    /** @return true if a search ran into the band limit (BLF) */
    fun bandLimitReached(): Boolean = read()[0].toInt() and BLF != 0

    /** @return true if the station is received in stereo */
    fun isStereo(): Boolean = read()[2].toInt() and STEREO != 0

    /** @return level ADC, 0-15 (about 3 dB per step, no absolute scale) */
    fun signalLevel(): Int = (read()[3].toInt() and 0xFF) shr 4

    /** @return raw IF counter, 0-127; about 0x37 (225 kHz) when on tune */
    fun ifCounter(): Int = read()[2].toInt() and 0x7F

    /** Read and decode all status fields from one 5-byte read. */
    fun readStatus(): Status {
        val r = read()
        return Status(
            frequencyMhz = pllToFreq(pllOf(r), highSide, clock),
            ready = r[0].toInt() and RF != 0,
            bandLimit = r[0].toInt() and BLF != 0,
            stereo = r[2].toInt() and STEREO != 0,
            signalLevel = (r[3].toInt() and 0xFF) shr 4,
            ifCounter = r[2].toInt() and 0x7F
        )
    }
}
