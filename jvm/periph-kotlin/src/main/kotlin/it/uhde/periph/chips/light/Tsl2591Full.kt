package it.uhde.periph.chips.light

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * TSL2591 full interface — extends [Tsl2591Minimal] with raw counts, gain and
 * integration time, auto-gain, power control, the persist and no-persist
 * threshold windows, persistence, sleep-after-interrupt, special-function
 * interrupt commands, status, reset and interrupt delivery.
 *
 * @param connection I²C register connection bound to the device (0x29)
 * @throws IOException on bus error, an unexpected ID or an AVALID timeout
 */
class Tsl2591Full(connection: RegisterConnection) : Tsl2591Minimal(connection) {

    /** Decoded STATUS register: AVALID, AINT (ALS interrupt) and NPINTR (no-persist interrupt). */
    data class Status(val avalid: Boolean, val aint: Boolean, val npintr: Boolean)

    companion object {
        /** Interrupt source: STATUS.AINT, channel 0 outside AILT/AIHT for the persistence count. */
        const val SOURCE_ALS = 0x10

        /** Interrupt source: STATUS.NPINTR, channel 0 outside NPAILT/NPAIHT after one integration. */
        const val SOURCE_NO_PERSIST = 0x20

        /** Default lower channel-0 limit of [autoGain]. */
        const val AUTO_GAIN_MIN_COUNT = 100

        /** Default upper channel-0 limit of [autoGain]. */
        const val AUTO_GAIN_MAX_COUNT = 30000

        private const val CMD_FORCE_INT = 0xE4
        private const val CMD_CLEAR_ALS = 0xE6
        private const val CMD_CLEAR_BOTH = 0xE7
        private const val CMD_CLEAR_NP = 0xEA
        private const val REG_AILTL = 0x04
        private const val REG_NPAILTL = 0x08
        private const val REG_PERSIST = 0x0C
        private const val ENABLE_AIEN = 0x10
        private const val ENABLE_SAI = 0x40
        private const val ENABLE_NPIEN = 0x80
        private const val CONFIG_SRESET = 0x80
        // PERSIST.APERS code -> consecutive out-of-range cycles.
        private val PERSIST_CYCLES = intArrayOf(0, 1, 2, 3, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60)
        private val GAINS = intArrayOf(GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH, GAIN_MAX)
    }

    @Volatile
    private var callback: ((Int) -> Unit)? = null
    private var intPinUsed: InputPin? = null
    private var pollThread: Thread? = null

    @Volatile
    private var polling = false

    /** Fixed edge handler so offEdge() can remove the exact instance that was registered. */
    private val edgeHandler = EdgeHandler { handleInterrupt() }

    private fun writeEnable() = writeByte(REG_ENABLE, enableBits)

    private fun writeConfig() {
        writeByte(REG_CONFIG, curGain or curATime)
        if (enableBits and ENABLE_AEN != 0) {
            // Restart the integration so AVALID only reports data taken with the new setting.
            writeByte(REG_ENABLE, enableBits and ENABLE_AEN.inv())
            writeEnable()
        }
    }

    private fun command(cmd: Int) = connection.write(byteArrayOf(cmd.toByte()))

    /**
     * Read both ADC channels in one block read (waits for AVALID).
     *
     * @return channel 0 (visible + IR) and channel 1 (IR) counts
     */
    fun readRaw(): Pair<Int, Int> = readChannels()

    /** Read the illuminance in lux; same as [read]. */
    fun readLux(): Double = read()

    /**
     * Set the ADC gain (CONFIG.AGAIN); while the ALS is enabled the integration restarts.
     *
     * @param gain [GAIN_LOW], [GAIN_MEDIUM], [GAIN_HIGH] or [GAIN_MAX]
     * @throws IllegalArgumentException on any other value
     */
    fun setGain(gain: Int) {
        require(validGain(gain)) { "gain must be GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH or GAIN_MAX" }
        curGain = gain
        writeConfig()
    }

    /** Current ADC gain ([GAIN_LOW] … [GAIN_MAX]). */
    fun getGain(): Int = curGain

    /**
     * Set the integration time (CONFIG.ATIME); while the ALS is enabled the integration restarts.
     *
     * @param atime [ATIME_100MS] … [ATIME_600MS] (0–5)
     * @throws IllegalArgumentException on any other value
     */
    fun setIntegrationTime(atime: Int) {
        require(atime in 0..ATIME_600MS) { "atime must be 0-5" }
        curATime = atime
        writeConfig()
    }

    /** Current integration time setting (0–5). */
    fun getIntegrationTime(): Int = curATime

    /** Current integration time in s, (ATIME + 1) × 0.1. */
    fun integrationTime(): Double = (curATime + 1) * 0.1

    /**
     * Raise or lower the gain until channel 0 lies within the limits: one gain up
     * while channel 0 is below [minCount], one gain down while it is above
     * [maxCount] or a channel saturates, waiting for a fresh integration after
     * every change; stops at the end of the gain range. The integration time is
     * not changed.
     *
     * @param minCount lower channel-0 limit in counts
     * @param maxCount upper channel-0 limit in counts
     * @return the selected gain
     */
    @JvmOverloads
    fun autoGain(minCount: Int = AUTO_GAIN_MIN_COUNT, maxCount: Int = AUTO_GAIN_MAX_COUNT): Int {
        var index = curGain shr 4
        for (step in 0 until 8) {
            val (ch0, ch1) = readChannels()
            val limit = saturationCount(curATime)
            index = when {
                (ch0 > maxCount || ch0 >= limit || ch1 >= limit) && index > 0 -> index - 1
                ch0 < minCount && index < GAINS.size - 1 -> index + 1
                else -> break
            }
            setGain(GAINS[index])
        }
        return curGain
    }

    /** Power up and enable the ALS (ENABLE.PON | AEN); keeps the interrupt enables. */
    fun enable() {
        enableBits = enableBits or ENABLE_PON or ENABLE_AEN
        writeEnable()
    }

    /** Power down (ENABLE.PON = AEN = 0); keeps the interrupt enables. */
    fun disable() {
        enableBits = enableBits and (ENABLE_PON or ENABLE_AEN).inv()
        writeEnable()
    }

    /** STATUS.AVALID: an integration completed since the ALS was enabled. */
    fun dataValid(): Boolean = readByte(REG_STATUS) and STATUS_AVALID != 0

    /**
     * Set a channel-0 interrupt window in one 4-byte auto-increment write.
     *
     * @param low low threshold, channel-0 counts 0–65535
     * @param high high threshold, channel-0 counts 0–65535
     * @param noPersist false for AILT/AIHT (persist filter), true for NPAILT/NPAIHT
     * @throws IllegalArgumentException if a value is outside 0–65535
     */
    @JvmOverloads
    fun setThresholds(low: Int, high: Int, noPersist: Boolean = false) {
        require(low in 0..0xFFFF && high in 0..0xFFFF) { "threshold must be 0-65535" }
        connection.write(CMD or (if (noPersist) REG_NPAILTL else REG_AILTL),
            byteArrayOf(low.toByte(), (low shr 8).toByte(), high.toByte(), (high shr 8).toByte()))
    }

    /**
     * Set the persist filter (PERSIST.APERS).
     *
     * @param cycles 0–60 consecutive out-of-range cycles, rounded to the nearest
     *   valid value (0, 1, 2, 3, 5, 10, 15, …, 60; ties go down)
     * @throws IllegalArgumentException if cycles is outside 0–60
     */
    fun setPersistence(cycles: Int) {
        require(cycles in 0..60) { "cycles must be 0-60" }
        var best = 0
        for (code in PERSIST_CYCLES.indices) {
            if (Math.abs(PERSIST_CYCLES[code] - cycles) < Math.abs(PERSIST_CYCLES[best] - cycles)) best = code
        }
        writeByte(REG_PERSIST, best)
    }

    /**
     * Set ENABLE.SAI: power down at the end of the ALS cycle that raised an interrupt.
     *
     * @param enabled true to sleep after an interrupt
     */
    fun setSleepAfterInterrupt(enabled: Boolean) {
        enableBits = if (enabled) enableBits or ENABLE_SAI else enableBits and ENABLE_SAI.inv()
        writeEnable()
    }

    /** Force AINT and NPINTR (special function 0xE4). */
    fun forceInterrupt() = command(CMD_FORCE_INT)

    /**
     * Clear interrupts with a special function: 0xE6 (ALS), 0xEA (no-persist) or 0xE7 (both).
     *
     * @param noPersist clear the no-persist interrupt instead of the ALS one
     * @param both clear both; overrides [noPersist]
     */
    @JvmOverloads
    fun clearInterrupt(noPersist: Boolean = false, both: Boolean = false) =
        command(if (both) CMD_CLEAR_BOTH else if (noPersist) CMD_CLEAR_NP else CMD_CLEAR_ALS)

    /** Read and decode STATUS. */
    fun status(): Status {
        val v = readByte(REG_STATUS)
        return Status(v and STATUS_AVALID != 0, v and SOURCE_ALS != 0, v and SOURCE_NO_PERSIST != 0)
    }

    /** The ID register (0x50). */
    fun deviceId(): Int = readByte(REG_ID)

    /**
     * Reset the chip (CONFIG.SRESET; a missing acknowledge is ignored) and re-apply the
     * Minimal defaults: medium gain, 100 ms, ALS enabled, interrupts off; waits for AVALID.
     */
    fun reset() {
        try {
            writeByte(REG_CONFIG, CONFIG_SRESET)
        } catch (ignored: IOException) {
            // the chip may not acknowledge the reset write
        }
        sleepMs(10)
        applyDefaults()
    }

    /**
     * Compute lux from raw counts (no bus access); see [Tsl2591Minimal.calculateLux].
     *
     * @return lux; 0 for ch0 = 0
     */
    fun luxFromRaw(ch0: Int, ch1: Int, gain: Int, atime: Int): Double = calculateLux(ch0, ch1, gain, atime)

    /**
     * Enable interrupt sources on INT.
     *
     * @param source [SOURCE_ALS] (ENABLE.AIEN), [SOURCE_NO_PERSIST] (ENABLE.NPIEN) or both or-ed
     */
    fun enableInterrupt(source: Int) {
        if (source and SOURCE_ALS != 0) enableBits = enableBits or ENABLE_AIEN
        if (source and SOURCE_NO_PERSIST != 0) enableBits = enableBits or ENABLE_NPIEN
        writeEnable()
    }

    /**
     * Disable interrupt sources.
     *
     * @param source [SOURCE_ALS], [SOURCE_NO_PERSIST] or both or-ed
     */
    fun disableInterrupt(source: Int) {
        if (source and SOURCE_ALS != 0) enableBits = enableBits and ENABLE_AIEN.inv()
        if (source and SOURCE_NO_PERSIST != 0) enableBits = enableBits and ENABLE_NPIEN.inv()
        writeEnable()
    }

    /**
     * Read STATUS and clear the reported interrupts with the matching special function.
     *
     * @return pending sources ([SOURCE_ALS] | [SOURCE_NO_PERSIST]), 0 if none
     */
    fun pollInterrupt(): Int {
        val sources = readByte(REG_STATUS) and (SOURCE_ALS or SOURCE_NO_PERSIST)
        when (sources) {
            SOURCE_ALS or SOURCE_NO_PERSIST -> clearInterrupt(both = true)
            SOURCE_NO_PERSIST -> clearInterrupt(noPersist = true)
            SOURCE_ALS -> clearInterrupt()
        }
        return sources
    }

    /**
     * Subscribe to INT assertions (falling edge). `callback(status)` receives the
     * pending sources as returned by [pollInterrupt], which also clears them. With a
     * pin the handler runs on the edge; without one a polling thread runs it once per
     * integration time.
     *
     * @param intPin overrides `connection.intPin()`, or null
     * @param callback called with the pending sources
     */
    @Synchronized
    fun onInterrupt(intPin: InputPin? = null, callback: (Int) -> Unit) {
        this.callback = callback
        startDelivery(intPin ?: connection.intPin())
    }

    private fun startDelivery(pin: InputPin?) {
        stopDelivery()
        intPinUsed = pin
        if (pin != null) {
            pin.onEdge(edgeHandler, EdgeTrigger.FALLING)
        } else {
            polling = true
            val period = (curATime + 1) * 100L
            pollThread = Thread({
                while (polling) {
                    handleInterrupt()
                    try {
                        Thread.sleep(period)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }, "tsl2591-poll").also {
                it.isDaemon = true
                it.start()
            }
        }
    }

    private fun stopDelivery() {
        intPinUsed?.offEdge(edgeHandler)
        intPinUsed = null
        polling = false
        pollThread?.interrupt()
        pollThread = null
    }

    /** Unsubscribe and stop delivery. */
    @Synchronized
    fun offInterrupt() {
        stopDelivery()
        callback = null
    }

    private fun handleInterrupt() {
        try {
            val sources = pollInterrupt()
            if (sources != 0) callback?.invoke(sources)
        } catch (ignored: IOException) {
            // bus error; wait for the next edge or tick rather than propagating
        }
    }
}
