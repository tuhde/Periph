package it.uhde.periph.chips.comms

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.OutputPin
import java.io.IOException
import kotlin.math.floor

/**
 * Si4702/Si4703 — single-chip FM stereo radio tuner with I²C interface (minimal driver).
 *
 * One driver serves both parts: the Si4703 adds an RDS decoder. Tunes to a station, adjusts
 * volume, mutes, and seeks the next station. The chip has no register-pointer byte: writes
 * always start at register 0x02 and reads at 0x0A (wrapping from 0x0F to 0x00). The driver
 * keeps a shadow of registers 0x02-0x07 and resends 0x02 upward on every change; register 0x07
 * is only written during the crystal start-up and in standby.
 *
 * The chip must be reset into 2-wire mode since power-on (see [reset2wire]). The constructor
 * runs the initialization sequence (about 0.3 s, 0.9 s with the crystal oscillator). The 3-wire
 * interface is not SPI compatible and is not supported.
 *
 * Fixed I²C address: 0x10.
 *
 * @param connection        I²C connection bound to address 0x10
 * @param frequencyMhz      initial frequency in MHz (default 100.0)
 * @param volume            initial volume, 0 (mute) to 15 (default 8)
 * @param crystalOscillator true if a 32.768 kHz crystal sits on RCLK and GPIO3 (default false)
 */
open class Si4703Minimal @JvmOverloads constructor(
    protected val connection: Connection,
    frequencyMhz: Double = 100.0,
    volume: Int = 8,
    crystalOscillator: Boolean = false
) {
    protected val regs = IntArray(6)
    protected var band: Int = BAND_US_EUROPE
    protected var space: Int = SPACE_100K
    protected val crystal: Boolean = crystalOscillator
    protected var standby: Boolean = false
    protected var ahiz: Boolean = false
    protected var rdsBefore: Boolean = false
    protected var muteBefore: Boolean = false
    protected var currentFreq: Double = frequencyMhz
    protected var device: Int = 0
    protected var revision: Int = 0
    protected var firmware: Int = 0

    init {
        require(volume in 0..15) { "volume must be 0-15" }
        checkFrequency(frequencyMhz)
        var w = readWords(16)
        if (w[6] != DEVICE_ID) throw IOException(String.format("Si4703 not found (DEVICEID 0x%04X)", w[6]))
        System.arraycopy(w, 8, regs, 0, 6)
        if (crystal) {
            regs[5] = 0x8100
            writeRegs(5)
            sleepMs(500)
        }
        regs[0] = DMUTE or SKMODE or ENABLE
        writeRegs(0)
        sleepMs(110)
        w = readWords(16)
        device = (w[7] shr 6) and 0x0F
        revision = (w[7] shr 10) and 0x3F
        firmware = w[7] and 0x3F

        regs[2] = DE
        regs[3] = (0x19 shl 8) or (SPACE_100K shl 4) or volume
        regs[4] = (4 shl 4) or 8
        writeRegs(4)
        setFrequency(frequencyMhz)
    }

    companion object {
        const val BAND_US_EUROPE = 0
        const val BAND_JAPAN_WIDE = 1
        const val BAND_JAPAN = 2

        const val SPACE_200K = 0
        const val SPACE_100K = 1
        const val SPACE_50K = 2

        const val GPIO_HIGH_Z = 0
        const val GPIO_FUNCTION = 1
        const val GPIO_LOW = 2
        const val GPIO_HIGH = 3

        const val SOURCE_RDS_READY = 0x01
        const val SOURCE_SEEK_TUNE_COMPLETE = 0x02

        @JvmField protected val BASE_KHZ = intArrayOf(87500, 76000, 76000)
        @JvmField protected val TOP_KHZ = intArrayOf(108000, 108000, 90000)
        @JvmField protected val SPACE_KHZ = intArrayOf(200, 100, 50)

        const val DEVICE_ID = 0x1242

        const val DSMUTE = 0x8000
        const val DMUTE = 0x4000
        const val MONO = 0x2000
        const val RDSM = 0x0800
        const val SKMODE = 0x0400
        const val SEEKUP = 0x0200
        const val SEEK = 0x0100
        const val DISABLE = 0x0040
        const val ENABLE = 0x0001
        const val TUNE = 0x8000
        const val RDSIEN = 0x8000
        const val STCIEN = 0x4000
        const val RDS = 0x1000
        const val DE = 0x0800
        const val AGCD = 0x0400
        const val VOLEXT = 0x0100
        const val AHIZEN = 0x4000
        const val RDSR = 0x8000
        const val STC = 0x4000
        const val SFBL = 0x2000
        const val AFCRL = 0x1000
        const val RDSS = 0x0800
        const val ST = 0x0100

        /**
         * Reset the chip into 2-wire mode. Call it before creating the I²C bus.
         *
         * With [sdio] (datasheet method 1) SDIO is held low during the rising edge of RST; SEN
         * must be high. Pass `null` (method 2) when the board straps GPIO1 and GPIO3 high; only
         * RST is pulsed. The caller releases SDIO afterwards.
         */
        @JvmStatic
        @JvmOverloads
        fun reset2wire(rst: OutputPin, sdio: OutputPin? = null) {
            sdio?.set(false)
            rst.set(false)
            sleepMs(1)
            rst.set(true)
            sleepMs(1)
        }

        @JvmStatic
        protected fun sleepMs(ms: Int) {
            try {
                Thread.sleep(ms.toLong())
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    protected fun writeRegs(last: Int) {
        val buf = ByteArray((last + 1) * 2)
        for (i in 0..last) {
            buf[i * 2] = (regs[i] shr 8).toByte()
            buf[i * 2 + 1] = (regs[i] and 0xFF).toByte()
        }
        connection.write(buf)
    }

    protected fun readWords(count: Int): IntArray {
        val buf = connection.read(count * 2)
        return IntArray(count) { ((buf[it * 2].toInt() and 0xFF) shl 8) or (buf[it * 2 + 1].toInt() and 0xFF) }
    }

    protected fun checkActive() {
        check(!standby) { "chip is in standby" }
    }

    protected fun checkFrequency(frequencyMhz: Double) {
        val khz = floor(frequencyMhz * 1000.0 + 0.5).toLong()
        require(khz >= BASE_KHZ[band] && khz <= TOP_KHZ[band]) { "frequency out of band: $frequencyMhz" }
    }

    protected fun chanFor(frequencyMhz: Double): Int {
        val khz = floor(frequencyMhz * 1000.0 + 0.5).toLong()
        return Math.round((khz - BASE_KHZ[band]) / SPACE_KHZ[space].toDouble()).toInt()
    }

    protected fun chanToFreq(chan: Int): Double = (BASE_KHZ[band] + chan * SPACE_KHZ[space].toDouble()) / 1000.0

    /** Poll STATUSRSSI until STC equals [set]; returns the two status words. */
    protected fun waitStc(set: Boolean, pollMs: Int, timeoutMs: Int): IntArray {
        var elapsed = 0
        while (true) {
            val status = readWords(2)
            if (((status[0] and STC) != 0) == set) return status
            if (elapsed >= timeoutMs) throw IOException("timeout waiting for STC")
            sleepMs(pollMs)
            elapsed += pollMs
        }
    }

    /**
     * Tune to the nearest channel, blocking until the tune completes.
     *
     * @throws IllegalArgumentException outside the band
     * @throws IllegalStateException in standby
     * @throws IOException on I²C error or timeout
     */
    fun setFrequency(frequencyMhz: Double) {
        checkActive()
        checkFrequency(frequencyMhz)
        regs[1] = TUNE or chanFor(frequencyMhz)
        writeRegs(1)
        sleepMs(60)
        var failure: IOException? = null
        try {
            waitStc(true, 10, 500)
        } catch (e: IOException) {
            failure = e
        }
        regs[1] = regs[1] and TUNE.inv()
        writeRegs(1)
        if (failure != null) throw failure
        waitStc(false, 10, 100)
        currentFreq = frequencyMhz
    }

    /** Read the tuned frequency from READCHAN, in MHz. */
    fun frequency(): Double {
        checkActive()
        return chanToFreq(readWords(2)[1] and 0x03FF)
    }

    /** Set the output volume, 0 (mute) to 15. */
    fun setVolume(level: Int) {
        require(level in 0..15) { "volume must be 0-15" }
        regs[3] = (regs[3] and 0x000F.inv()) or level
        writeRegs(3)
    }

    /** Mute (true, DMUTE = 0) or unmute (false) the audio output. */
    fun mute(enable: Boolean) {
        regs[0] = if (enable) regs[0] and DMUTE.inv() else regs[0] or DMUTE
        writeRegs(0)
    }

    /**
     * Seek to the next station, blocking until the seek completes.
     *
     * @param up true to seek upward
     * @return the new frequency in MHz, or `null` if the seek hit the band limit
     */
    fun seek(up: Boolean): Double? {
        checkActive()
        regs[0] = if (up) regs[0] or SEEKUP else regs[0] and SEEKUP.inv()
        regs[0] = regs[0] or SEEK
        writeRegs(0)
        val channels = (TOP_KHZ[band] - BASE_KHZ[band]) / SPACE_KHZ[space] + 1
        var status: IntArray? = null
        var failure: IOException? = null
        try {
            status = waitStc(true, if (crystal) 200 else 50, 60 * channels + 1000)
        } catch (e: IOException) {
            failure = e
        }
        regs[0] = regs[0] and SEEK.inv()
        writeRegs(0)
        if (failure != null) throw failure
        waitStc(false, 10, 100)
        if ((status!![0] and SFBL) != 0) return null
        currentFreq = chanToFreq(status[1] and 0x03FF)
        return currentFreq
    }
}
