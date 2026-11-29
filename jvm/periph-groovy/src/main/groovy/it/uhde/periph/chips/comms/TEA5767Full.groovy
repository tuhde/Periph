package it.uhde.periph.chips.comms

import groovy.transform.CompileStatic

import it.uhde.periph.connection.Connection

import java.io.IOException

/**
 * TEA5767 — single-chip FM stereo radio (full driver).
 *
 * <p>Extends {@link TEA5767Minimal} with band, clock, injection and
 * audio-processing configuration, standby, the software ports, and status
 * readout.
 */
@CompileStatic
class TEA5767Full extends TEA5767Minimal {

    /** Search band limits 87.5-108 MHz (US/Europe). */
    public static final int BAND_US_EUROPE = 0
    /** Search band limits 76-91 MHz (Japan). */
    public static final int BAND_JAPAN = 1

    /** De-emphasis time constant 50 µs (Europe and most of the world). */
    public static final int DE_EMPHASIS_50US = 0
    /** De-emphasis time constant 75 µs (US). */
    public static final int DE_EMPHASIS_75US = 1

    /** Search stop level low (level ADC = 5). */
    public static final int SSL_LOW = 1
    /** Search stop level mid (level ADC = 7). */
    public static final int SSL_MID = 2
    /** Search stop level high (level ADC = 10). */
    public static final int SSL_HIGH = 3

    /**
     * Decoded status from one 5-byte read.
     *
     * <p>{@code frequencyMhz} tuned frequency in MHz, rounded to 0.05 MHz
     * {@code ready} RF, the last preset or search has completed
     * {@code bandLimit} BLF, a search ran into the band limit
     * {@code stereo} stereo reception; {@code signalLevel} level ADC, 0-15
     * {@code ifCounter} raw IF counter, 0-127.
     */
    static class Status {
        final double frequencyMhz
        final boolean ready
        final boolean bandLimit
        final boolean stereo
        final int signalLevel
        final int ifCounter

        Status(double frequencyMhz, boolean ready, boolean bandLimit, boolean stereo,
               int signalLevel, int ifCounter) {
            this.frequencyMhz = frequencyMhz
            this.ready = ready
            this.bandLimit = bandLimit
            this.stereo = stereo
            this.signalLevel = signalLevel
            this.ifCounter = ifCounter
        }
    }

    /**
     * Construct the driver. Same arguments as {@link TEA5767Minimal}.
     *
     * @param connection    I²C connection bound to address 0x60 (plain read/write)
     * @param frequencyMhz  initial frequency in MHz, 76.0-108.0
     * @throws IOException on I²C error
     */
    public TEA5767Full(Connection connection, double frequencyMhz) throws IOException {
        super(connection, frequencyMhz)
    }

    /**
     * Construct the driver at the default frequency of 100.0 MHz.
     *
     * @param connection I²C connection bound to address 0x60
     * @throws IOException on I²C error
     */
    public TEA5767Full(Connection connection) throws IOException {
        super(connection)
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
     * @throws IOException on I²C error
     * @throws IllegalArgumentException if a constant is out of range (nothing changed)
     */
    public void configure(int band, int clock, boolean highSideInjection, int deEmphasis,
                          int searchStopLevel) throws IOException {
        if (band < 0 || band > 1 || clock < 0 || clock > 2 || deEmphasis < 0 || deEmphasis > 1
                || searchStopLevel < 1 || searchStopLevel > 3) {
            throw new IllegalArgumentException("configure: constant out of range")
        }
        this.clock = clock
        this.highSide = highSideInjection
        setBit(3, BL, band == BAND_JAPAN)
        setBit(3, XTAL, clock == CLOCK_32K)
        setBit(4, PLLREF, clock == CLOCK_6M5)
        setBit(2, HLSI, highSideInjection)
        setBit(4, DTC, deEmphasis == DE_EMPHASIS_75US)
        w[2] = (w[2] & ~SSL_MASK & 0xFF) | (searchStopLevel << SSL_SHIFT)
        tune(freq)
    }

    private void setAndWrite(int index, int mask, boolean enable) throws IOException {
        setBit(index, mask, enable)
        write()
    }

    /**
     * Force mono or allow stereo.
     *
     * @param enable true to force mono, false to allow stereo
     * @throws IOException on I²C error
     */
    public void setMono(boolean enable) throws IOException {
        setAndWrite(2, MS, enable)
    }

    /**
     * Mute the left and/or right channel; a muted channel forces mono.
     *
     * @param left  true to mute the left channel
     * @param right true to mute the right channel
     * @throws IOException on I²C error
     */
    public void setChannelMute(boolean left, boolean right) throws IOException {
        setBit(2, ML, left)
        setBit(2, MR, right)
        write()
    }

    /**
     * Enable or disable soft mute (attenuation at low RF level).
     *
     * @param enable true to enable soft mute
     * @throws IOException on I²C error
     */
    public void setSoftMute(boolean enable) throws IOException {
        setAndWrite(3, SMUTE, enable)
    }

    /**
     * Enable or disable high cut control (signal-dependent audio bandwidth).
     *
     * @param enable true to enable high cut control
     * @throws IOException on I²C error
     */
    public void setHighCutControl(boolean enable) throws IOException {
        setAndWrite(3, HCC, enable)
    }

    /**
     * Enable or disable stereo noise cancelling (signal-dependent blend).
     *
     * @param enable true to enable stereo noise cancelling
     * @throws IOException on I²C error
     */
    public void setStereoNoiseCancel(boolean enable) throws IOException {
        setAndWrite(3, SNC, enable)
    }

    /**
     * Enter or leave standby (low-current mode, bus stays active). Leaving
     * standby blocks until the tuning has settled.
     *
     * @param enable true to enter standby, false to wake up
     * @throws IOException on I²C error
     */
    public void standby(boolean enable) throws IOException {
        setAndWrite(3, STBY, enable)
        if (!enable) waitTuned()
    }

    /**
     * Drive one of the open-collector software ports.
     *
     * @param port 1 (SWPORT1) or 2 (SWPORT2)
     * @param high true releases the pin (HIGH), false pulls it LOW
     * @throws IOException on I²C error
     * @throws IllegalArgumentException if port is not 1 or 2 (nothing written)
     */
    public void setPort(int port, boolean high) throws IOException {
        if (port == 1) setAndWrite(2, SWP1, high)
        else if (port == 2) setAndWrite(3, SWP2, high)
        else throw new IllegalArgumentException("port must be 1 or 2")
    }

    /**
     * Route the ready flag to pin SWPORT1 instead of software port 1.
     *
     * @param enable true to make SWPORT1 the ready-flag output
     * @throws IOException on I²C error
     */
    public void setSearchIndicator(boolean enable) throws IOException {
        setAndWrite(3, SI, enable)
    }

    /**
     * Check the ready flag.
     *
     * @return true if the last preset or search has completed
     * @throws IOException on I²C error
     */
    public boolean isReady() throws IOException {
        return (read()[0] & RF) != 0
    }

    /**
     * Check the band limit flag.
     *
     * @return true if a search ran into the band limit
     * @throws IOException on I²C error
     */
    public boolean bandLimitReached() throws IOException {
        return (read()[0] & BLF) != 0
    }

    /**
     * Check the stereo indicator.
     *
     * @return true if the station is received in stereo
     * @throws IOException on I²C error
     */
    public boolean isStereo() throws IOException {
        return (read()[2] & STEREO) != 0
    }

    /**
     * Read the level ADC.
     *
     * @return signal level 0-15 (about 3 dB per step, no absolute scale)
     * @throws IOException on I²C error
     */
    public int signalLevel() throws IOException {
        return (read()[3] & 0xFF) >> 4
    }

    /**
     * Read the IF counter.
     *
     * @return raw IF count 0-127; about 0x37 (225 kHz) when on tune
     * @throws IOException on I²C error
     */
    public int ifCounter() throws IOException {
        return read()[2] & 0x7F
    }

    /**
     * Read and decode all status fields from one 5-byte read.
     *
     * @return decoded status snapshot
     * @throws IOException on I²C error
     */
    public Status readStatus() throws IOException {
        byte[] r = read()
        return new Status(pllToFreq(pllOf(r), highSide, clock), (r[0] & RF) != 0, (r[0] & BLF) != 0,
                (r[2] & STEREO) != 0, (r[3] & 0xFF) >> 4, r[2] & 0x7F)
    }
}
