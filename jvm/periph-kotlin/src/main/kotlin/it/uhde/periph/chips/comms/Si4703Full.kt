package it.uhde.periph.chips.comms

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import java.io.IOException

/**
 * Si4702/Si4703 — full driver. Extends [Si4703Minimal] with band and seek configuration, soft
 * mute, stereo blend, AGC, GPIO, RSSI and stereo status, RDS (Si4703), standby and the GPIO2
 * interrupt.
 *
 * @param connection        I²C connection bound to address 0x10
 * @param frequencyMhz      initial frequency in MHz (default 100.0)
 * @param volume            initial volume, 0 (mute) to 15 (default 8)
 * @param crystalOscillator true if a 32.768 kHz crystal sits on RCLK and GPIO3 (default false)
 */
class Si4703Full @JvmOverloads constructor(
    connection: Connection,
    frequencyMhz: Double = 100.0,
    volume: Int = 8,
    crystalOscillator: Boolean = false
) : Si4703Minimal(connection, frequencyMhz, volume, crystalOscillator) {

    companion object {
        // Kotlin does not expose a superclass companion object's members through the subclass
        // name, so these are re-declared for callers using Si4703Full.BAND_*/SPACE_*/GPIO_*.
        const val BAND_US_EUROPE = Si4703Minimal.BAND_US_EUROPE
        const val BAND_JAPAN_WIDE = Si4703Minimal.BAND_JAPAN_WIDE
        const val BAND_JAPAN = Si4703Minimal.BAND_JAPAN
        const val SPACE_200K = Si4703Minimal.SPACE_200K
        const val SPACE_100K = Si4703Minimal.SPACE_100K
        const val SPACE_50K = Si4703Minimal.SPACE_50K
        const val GPIO_HIGH_Z = Si4703Minimal.GPIO_HIGH_Z
        const val GPIO_FUNCTION = Si4703Minimal.GPIO_FUNCTION
        const val GPIO_LOW = Si4703Minimal.GPIO_LOW
        const val GPIO_HIGH = Si4703Minimal.GPIO_HIGH
        const val SOURCE_RDS_READY = Si4703Minimal.SOURCE_RDS_READY
        const val SOURCE_SEEK_TUNE_COMPLETE = Si4703Minimal.SOURCE_SEEK_TUNE_COMPLETE
    }

    private var callback: ((Int) -> Unit)? = null
    private var edgePin: InputPin? = null
    private var edgeHandler: EdgeHandler? = null
    @Volatile private var pollRunning = false

    /**
     * Select band, channel spacing, de-emphasis and the seek limit behaviour, then re-tune to the
     * current frequency limited to the new band.
     *
     * @param deEmphasisUs 50 or 75 (microseconds)
     * @param seekWrap     true to wrap around at the band limit, false to stop
     */
    fun configure(band: Int, space: Int, deEmphasisUs: Int, seekWrap: Boolean) {
        require(band in 0..2 && space in 0..2 && (deEmphasisUs == 50 || deEmphasisUs == 75)) {
            "invalid band, space or de-emphasis"
        }
        checkActive()
        this.band = band
        this.space = space
        regs[2] = if (deEmphasisUs == 50) regs[2] or DE else regs[2] and DE.inv()
        regs[3] = (regs[3] and 0x00F0.inv()) or (space shl 4) or (band shl 6)
        regs[0] = if (seekWrap) regs[0] and SKMODE.inv() else regs[0] or SKMODE
        writeRegs(3)
        setFrequency(currentFreq.coerceIn(BASE_KHZ[band] / 1000.0, TOP_KHZ[band] / 1000.0))
    }

    /** Set the seek qualifiers: RSSI threshold 0-127, SNR 0 (off) to 7, impulse count 0 (off) to 15. */
    fun configureSeek(threshold: Int, snr: Int, impulse: Int) {
        require(threshold in 0..127 && snr in 0..7 && impulse in 0..15) { "seek qualifier out of range" }
        regs[3] = (regs[3] and 0x00FF) or (threshold shl 8)
        regs[4] = (regs[4] and 0x00FF.inv()) or (snr shl 4) or impulse
        writeRegs(4)
    }

    /** Force mono output (true) or allow stereo (false). */
    fun setMono(enable: Boolean) {
        regs[0] = if (enable) regs[0] or MONO else regs[0] and MONO.inv()
        writeRegs(0)
    }

    /** Configure soft mute: enable, rate 0-3 and attenuation 0-3 (16, 14, 12, 10 dB). */
    fun setSoftmute(enable: Boolean, rate: Int, attenuation: Int) {
        require(rate in 0..3 && attenuation in 0..3) { "rate and attenuation must be 0-3" }
        regs[0] = if (enable) regs[0] and DSMUTE.inv() else regs[0] or DSMUTE
        regs[4] = (regs[4] and 0x0FFF) or (rate shl 14) or (attenuation shl 12)
        writeRegs(4)
    }

    /** Lower the volume range by 30 dB (VOLEXT). */
    fun setExtendedVolumeRange(enable: Boolean) {
        regs[4] = if (enable) regs[4] or VOLEXT else regs[4] and VOLEXT.inv()
        writeRegs(4)
    }

    /** Set the stereo/mono blend range (BLNDADJ), 0-3. */
    fun setStereoBlend(range: Int) {
        require(range in 0..3) { "range must be 0-3" }
        regs[2] = (regs[2] and 0x00C0.inv()) or (range shl 6)
        writeRegs(2)
    }

    /** Enable (true, AGCD = 0) or disable the automatic gain control. */
    fun setAgc(enable: Boolean) {
        regs[2] = if (enable) regs[2] and AGCD.inv() else regs[2] or AGCD
        writeRegs(2)
    }

    /**
     * Configure a general-purpose output. GPIO_FUNCTION is invalid on pin 1, and pin 3 is invalid
     * with the crystal oscillator.
     */
    fun setGpio(pin: Int, mode: Int) {
        require(pin in 1..3 && mode in 0..3 && !(pin == 1 && mode == GPIO_FUNCTION) && !(pin == 3 && crystal)) {
            "invalid GPIO pin or mode"
        }
        val shift = (pin - 1) * 2
        regs[2] = (regs[2] and (3 shl shift).inv()) or (mode shl shift)
        writeRegs(2)
    }

    private fun status(): Int {
        checkActive()
        return readWords(1)[0]
    }

    /** RSSI in dBµV, 0-75. */
    fun signalStrength(): Int = status() and 0xFF

    /** True if the station is received in stereo. */
    fun isStereo(): Boolean = (status() and ST) != 0

    /** True if AFCRL is clear and RSSI is at least the seek threshold. */
    fun isStation(): Boolean {
        val s = status()
        return (s and AFCRL) == 0 && (s and 0xFF) >= (regs[3] shr 8)
    }

    /** True on a Si4703 (CHIPID.DEV = 9). */
    fun hasRds(): Boolean = device == 9

    /** Enable or disable the RDS decoder (verbose mode). Si4703 only. */
    fun enableRds(enable: Boolean) {
        if (!hasRds()) throw UnsupportedOperationException("Si4702 has no RDS")
        if (enable) {
            regs[2] = regs[2] or RDS
            regs[0] = regs[0] or RDSM
        } else {
            regs[2] = regs[2] and RDS.inv()
            regs[0] = regs[0] and RDSM.inv()
        }
        writeRegs(2)
    }

    /** True if the RDS decoder is synchronised (RDSS). */
    fun rdsSynchronized(): Boolean = (status() and RDSS) != 0

    /** True if a new RDS group is ready (RDSR). */
    fun rdsReady(): Boolean = (status() and RDSR) != 0

    /**
     * Read the four RDS blocks if a group is ready.
     *
     * @param maxErrors highest accepted block error level, 0-2
     * @return `[A, B, C, D]`, or `null` if none is ready or a block is too corrupt
     */
    @JvmOverloads
    fun readRdsGroup(maxErrors: Int = 2): IntArray? {
        require(maxErrors in 0..2) { "maxErrors must be 0-2" }
        checkActive()
        val w = readWords(6)
        if ((w[0] and RDSR) == 0) return null
        val levels = intArrayOf((w[0] shr 9) and 3, (w[1] shr 14) and 3, (w[1] shr 12) and 3, (w[1] shr 10) and 3)
        if (levels.any { it > maxErrors }) return null
        return intArrayOf(w[2], w[3], w[4], w[5])
    }

    private fun writeAhiz(enable: Boolean) {
        val w = readWords(14)
        val reg7 = if (enable) w[13] or AHIZEN else w[13] and AHIZEN.inv()
        val buf = ByteArray(12)
        for (i in 0 until 6) {
            val v = if (i < 5) regs[i] else reg7
            buf[i * 2] = (v shr 8).toByte()
            buf[i * 2 + 1] = (v and 0xFF).toByte()
        }
        connection.write(buf)
        ahiz = enable
    }

    /**
     * Power down (true) or up (false) and re-tune. While in standby the tune, seek and status
     * calls throw [IllegalStateException].
     *
     * @param audioHighImpedance hold the audio outputs at VIO/2 while powered down
     */
    @JvmOverloads
    fun standby(enable: Boolean, audioHighImpedance: Boolean = false) {
        if (enable) {
            if (standby) return
            rdsBefore = (regs[2] and RDS) != 0
            muteBefore = (regs[0] and DMUTE) == 0
            regs[2] = regs[2] and RDS.inv()
            writeRegs(2)
            if (audioHighImpedance) writeAhiz(true)
            regs[0] = (regs[0] and DMUTE.inv()) or ENABLE or DISABLE
            writeRegs(0)
            sleepMs(2)
            regs[0] = regs[0] and (ENABLE or DISABLE).inv()
            standby = true
            return
        }
        if (!standby) return
        if (ahiz) writeAhiz(false)
        if (!muteBefore) regs[0] = regs[0] or DMUTE
        regs[0] = (regs[0] or ENABLE) and DISABLE.inv()
        writeRegs(0)
        sleepMs(110)
        standby = false
        if (rdsBefore) {
            regs[2] = regs[2] or RDS
            writeRegs(2)
        }
        setFrequency(currentFreq)
    }

    /** `[device, revision, firmware]` from CHIPID (device 1 = Si4702, 9 = Si4703). */
    fun partInfo(): IntArray = intArrayOf(device, revision, firmware)

    /** Enable interrupt sources (`SOURCE_*` bits) on GPIO2. */
    fun enableInterrupt(source: Int) {
        if ((source and SOURCE_RDS_READY) != 0) regs[2] = regs[2] or RDSIEN
        if ((source and SOURCE_SEEK_TUNE_COMPLETE) != 0) regs[2] = regs[2] or STCIEN
        regs[2] = (regs[2] and 0x000C.inv()) or (GPIO_FUNCTION shl 2)
        writeRegs(2)
    }

    /** Disable interrupt sources; GPIO2 returns to high impedance when none remain. */
    fun disableInterrupt(source: Int) {
        if ((source and SOURCE_RDS_READY) != 0) regs[2] = regs[2] and RDSIEN.inv()
        if ((source and SOURCE_SEEK_TUNE_COMPLETE) != 0) regs[2] = regs[2] and STCIEN.inv()
        if ((regs[2] and (RDSIEN or STCIEN)) == 0) regs[2] = regs[2] and 0x000C.inv()
        writeRegs(2)
    }

    /** Pending interrupt sources (`SOURCE_*` bits) from RDSR and STC. */
    fun pollInterrupt(): Int {
        val w = readWords(1)[0]
        return (if ((w and RDSR) != 0) SOURCE_RDS_READY else 0) or
            (if ((w and STC) != 0) SOURCE_SEEK_TUNE_COMPLETE else 0)
    }

    /**
     * Subscribe to GPIO2 pulses: a falling edge on `connection.intPin()`; without one, a 20 ms
     * polling thread. Call [enableInterrupt] first.
     *
     * @param callback receives the pending `SOURCE_*` bits
     */
    @Synchronized
    fun onInterrupt(callback: (Int) -> Unit) {
        offInterrupt()
        this.callback = callback
        val pin = connection.intPin()
        if (pin != null) {
            val handler = EdgeHandler { dispatch() }
            edgePin = pin
            edgeHandler = handler
            pin.onEdge(handler, EdgeTrigger.FALLING)
            return
        }
        pollRunning = true
        val thread = Thread({
            while (pollRunning) {
                dispatch()
                sleepMs(20)
            }
        }, "si4703-poll")
        thread.isDaemon = true
        thread.start()
    }

    /** Remove the subscription made by [onInterrupt]. */
    @Synchronized
    fun offInterrupt() {
        val pin = edgePin
        val handler = edgeHandler
        if (pin != null && handler != null) pin.offEdge(handler)
        edgePin = null
        edgeHandler = null
        pollRunning = false
        callback = null
    }

    private fun dispatch() {
        val cb = callback ?: return
        try {
            val s = pollInterrupt()
            if (s != 0) cb(s)
        } catch (e: IOException) {
            // bus error inside an interrupt context: drop this event
        }
    }
}
