package it.uhde.periph.chips.light

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * VCNL4040 full interface — extends [Vcnl4040Minimal] with the raw ALS and white
 * channels, ALS and PS configuration, thresholds, cancellation, active-force and
 * logic-output modes, power control, status and interrupt delivery. Fields that
 * share a word (0x03, 0x04) are changed by read-modify-write.
 *
 * @param connection I²C register connection bound to the device (0x60)
 * @throws IOException on bus error or an unexpected ID
 */
class Vcnl4040Full(connection: RegisterConnection) : Vcnl4040Minimal(connection) {

    companion object {
        private const val ALS_IT_MASK = 0x00C0
        private const val ALS_PERS_MASK = 0x000C
        private const val ALS_INT_EN = 0x0002
        private const val ALS_SD = 0x0001
        private const val PS_DUTY_MASK = 0x00C0
        private const val PS_PERS_MASK = 0x0030
        private const val PS_IT_MASK = 0x000E
        private const val PS_SD = 0x0001
        private const val PS_HD = 0x0800
        private const val PS_INT_CLOSE = 0x0100
        private const val PS_INT_AWAY = 0x0200
        private const val PS_MPS_MASK = 0x0060
        private const val PS_SMART_PERS = 0x0010
        private const val PS_AF = 0x0008
        private const val PS_TRIG = 0x0004
        private const val PS_SC_EN = 0x0001
        private const val WHITE_EN = 0x8000
        private const val PS_MS = 0x4000
        private const val LED_I_MASK = 0x0700
        private const val TRIGGER_WAIT_MS = 20
        private const val POLL_PERIOD_MS = 100L
        private const val SOURCES_ALS = SOURCE_ALS_HIGH or SOURCE_ALS_LOW
        private const val SOURCES_PS = SOURCE_PS_AWAY or SOURCE_PS_CLOSE

        private val ALS_PERS = intArrayOf(1, 2, 4, 8)
        private val PS_DUTY = intArrayOf(40, 80, 160, 320)
        private val PS_IT = doubleArrayOf(1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0, 8.0)
        private val PS_MPS = intArrayOf(1, 2, 4, 8)
        private val LED_MA = intArrayOf(50, 75, 100, 120, 140, 160, 180, 200)

        private fun code(table: IntArray, value: Int, message: String): Int {
            val i = table.indexOf(value)
            require(i >= 0) { message }
            return i
        }
    }

    private var logicOutput = false

    @Volatile
    private var callback: ((Int) -> Unit)? = null
    private var intPinUsed: InputPin? = null
    private var pollThread: Thread? = null

    @Volatile
    private var polling = false

    /** Fixed edge handler so offEdge() can remove the exact instance that was registered. */
    private val edgeHandler = EdgeHandler { handleInterrupt() }

    private fun update(cmd: Int, mask: Int, value: Int) {
        val word = readWord(cmd)
        writeWord(cmd, (word and mask.inv() and 0xFFFF) or (value and mask))
    }

    private fun setBit(cmd: Int, bit: Int, on: Boolean) = update(cmd, bit, if (on) bit else 0)

    /**
     * Read the raw ALS output.
     *
     * @return ALS_DATA counts (0–65535)
     * @throws IOException on bus error
     */
    fun readAls(): Int = readWord(REG_ALS_DATA)

    /**
     * Read the raw white-channel output (enable it with [setWhiteChannel]).
     *
     * @return WHITE_DATA counts (0–65535)
     * @throws IOException on bus error
     */
    fun readWhite(): Int = readWord(REG_WHITE_DATA)

    /**
     * Set the ALS integration time (ALS_IT): 80 ms = 0.1 lx/count … 640 ms = 0.0125 lx/count.
     *
     * @param milliseconds 80, 160, 320 or 640
     * @throws IllegalArgumentException for an invalid time
     * @throws IOException on bus error
     */
    fun setAlsIntegrationTime(milliseconds: Int) {
        val c = code(ALS_IT_MS, milliseconds, "milliseconds must be 80, 160, 320 or 640")
        update(REG_ALS_CONF, ALS_IT_MASK, c shl 6)
        alsItMs = milliseconds
    }

    /**
     * Read the ALS integration time.
     *
     * @return 80, 160, 320 or 640 ms
     * @throws IOException on bus error
     */
    fun getAlsIntegrationTime(): Int {
        alsItMs = ALS_IT_MS[(readWord(REG_ALS_CONF) and ALS_IT_MASK) shr 6]
        return alsItMs
    }

    /**
     * Set how many consecutive out-of-window ALS results raise the interrupt (ALS_PERS).
     *
     * @param count 1, 2, 4 or 8
     * @throws IllegalArgumentException for an invalid count
     * @throws IOException on bus error
     */
    fun setAlsPersistence(count: Int) =
        update(REG_ALS_CONF, ALS_PERS_MASK, code(ALS_PERS, count, "count must be 1, 2, 4 or 8") shl 2)

    /**
     * Power on the ALS (ALS_SD = 0).
     *
     * @throws IOException on bus error
     */
    fun alsEnable() = setBit(REG_ALS_CONF, ALS_SD, false)

    /**
     * Shut down the ALS (ALS_SD = 1).
     *
     * @throws IOException on bus error
     */
    fun alsDisable() = setBit(REG_ALS_CONF, ALS_SD, true)

    /**
     * Set the ALS interrupt window in counts (counts = lux / sensitivity).
     *
     * @param low ALS_THDL, 0–65535
     * @param high ALS_THDH, 0–65535
     * @throws IllegalArgumentException if a threshold is out of range
     * @throws IOException on bus error
     */
    fun setAlsThresholds(low: Int, high: Int) {
        require(low in 0..0xFFFF && high in 0..0xFFFF) { "thresholds must be 0-65535" }
        writeWord(REG_ALS_THDL, low)
        writeWord(REG_ALS_THDH, high)
    }

    /**
     * Read the ALS interrupt window.
     *
     * @return (low, high) counts
     * @throws IOException on bus error
     */
    fun getAlsThresholds(): Pair<Int, Int> = Pair(readWord(REG_ALS_THDL), readWord(REG_ALS_THDH))

    /**
     * Power on the PS (PS_SD = 0).
     *
     * @throws IOException on bus error
     */
    fun psEnable() = setBit(REG_PS_CONF12, PS_SD, false)

    /**
     * Shut down the PS (PS_SD = 1).
     *
     * @throws IOException on bus error
     */
    fun psDisable() = setBit(REG_PS_CONF12, PS_SD, true)

    /**
     * Select a 12- or 16-bit PS output (PS_HD); set it before the PS thresholds.
     *
     * @param bits 12 or 16
     * @throws IllegalArgumentException for another width
     * @throws IOException on bus error
     */
    fun setPsResolution(bits: Int) {
        require(bits == 12 || bits == 16) { "bits must be 12 or 16" }
        setBit(REG_PS_CONF12, PS_HD, bits == 16)
        psBits = bits
    }

    /**
     * Set the IRED on/off duty ratio to 1/ratio (PS_DUTY).
     *
     * @param ratio 40, 80, 160 or 320
     * @throws IllegalArgumentException for an invalid ratio
     * @throws IOException on bus error
     */
    fun setPsDuty(ratio: Int) =
        update(REG_PS_CONF12, PS_DUTY_MASK, code(PS_DUTY, ratio, "ratio must be 40, 80, 160 or 320") shl 6)

    /**
     * Set the PS integration time in units of T (PS_IT).
     *
     * @param t 1, 1.5, 2, 2.5, 3, 3.5, 4 or 8
     * @throws IllegalArgumentException for an invalid time
     * @throws IOException on bus error
     */
    fun setPsIntegrationTime(t: Double) {
        val i = PS_IT.indexOfFirst { it == t }
        require(i >= 0) { "t must be 1, 1.5, 2, 2.5, 3, 3.5, 4 or 8" }
        update(REG_PS_CONF12, PS_IT_MASK, i shl 1)
    }

    /**
     * Set how many consecutive PS hits raise the interrupt (PS_PERS).
     *
     * @param count 1–4
     * @throws IllegalArgumentException for an invalid count
     * @throws IOException on bus error
     */
    fun setPsPersistence(count: Int) {
        require(count in 1..4) { "count must be 1-4" }
        update(REG_PS_CONF12, PS_PERS_MASK, (count - 1) shl 4)
    }

    /**
     * Set the IRED pulses per PS measurement (PS_MPS).
     *
     * @param count 1, 2, 4 or 8
     * @throws IllegalArgumentException for an invalid count
     * @throws IOException on bus error
     */
    fun setPsMultiPulse(count: Int) =
        update(REG_PS_CONF3_MS, PS_MPS_MASK, code(PS_MPS, count, "count must be 1, 2, 4 or 8") shl 5)

    /**
     * Set the IRED pulse current (LED_I).
     *
     * @param milliamperes 50, 75, 100, 120, 140, 160, 180 or 200
     * @throws IllegalArgumentException for an invalid current
     * @throws IOException on bus error
     */
    fun setLedCurrent(milliamperes: Int) = update(REG_PS_CONF3_MS, LED_I_MASK,
        code(LED_MA, milliamperes, "milliamperes must be 50, 75, 100, 120, 140, 160, 180 or 200") shl 8)

    /**
     * Set the PS interrupt window in counts.
     *
     * @param low PS_THDL (away), 0–65535 (0–4095 at 12 bit)
     * @param high PS_THDH (close), 0–65535 (0–4095 at 12 bit)
     * @throws IllegalArgumentException if a threshold exceeds the current PS resolution
     * @throws IOException on bus error
     */
    fun setPsThresholds(low: Int, high: Int) {
        val limit = (1 shl psBits) - 1
        require(low in 0..limit && high in 0..limit) { "thresholds must be 0-$limit" }
        writeWord(REG_PS_THDL, low)
        writeWord(REG_PS_THDH, high)
    }

    /**
     * Read the PS interrupt window.
     *
     * @return (low, high) counts
     * @throws IOException on bus error
     */
    fun getPsThresholds(): Pair<Int, Int> = Pair(readWord(REG_PS_THDL), readWord(REG_PS_THDH))

    /**
     * Set the PS cancellation level subtracted from every result (PS_CANC); calibrate it
     * with no target in front of the sensor.
     *
     * @param level 0–65535 counts
     * @throws IllegalArgumentException if out of range
     * @throws IOException on bus error
     */
    fun setPsCancellation(level: Int) {
        require(level in 0..0xFFFF) { "level must be 0-65535" }
        writeWord(REG_PS_CANC, level)
    }

    /**
     * Enable or disable sunlight cancellation (PS_SC_EN).
     *
     * @param on true enables it
     * @throws IOException on bus error
     */
    fun setPsSunlightCancel(on: Boolean) = setBit(REG_PS_CONF3_MS, PS_SC_EN, on)

    /**
     * Enable or disable the white channel (WHITE_EN is active low: true writes 0).
     *
     * @param on true enables it
     * @throws IOException on bus error
     */
    fun setWhiteChannel(on: Boolean) = setBit(REG_PS_CONF3_MS, WHITE_EN, !on)

    /**
     * Enable or disable smart persistence (PS_SMART_PERS).
     *
     * @param on true enables it
     * @throws IOException on bus error
     */
    fun setPsSmartPersistence(on: Boolean) = setBit(REG_PS_CONF3_MS, PS_SMART_PERS, on)

    /**
     * Enable or disable active-force mode (PS_AF); the PS then measures only on [triggerPs].
     *
     * @param on true enables it
     * @throws IOException on bus error
     */
    fun setPsActiveForce(on: Boolean) = setBit(REG_PS_CONF3_MS, PS_AF, on)

    /**
     * Trigger one PS measurement in active-force mode: writes PS_TRIG (self-clearing),
     * waits 20 ms and reads PS_DATA.
     *
     * @return PS_DATA counts
     * @throws IOException on bus error
     */
    fun triggerPs(): Int {
        setBit(REG_PS_CONF3_MS, PS_TRIG, true)
        sleepMs(TRIGGER_WAIT_MS)
        return readWord(REG_PS_DATA)
    }

    /**
     * Switch INT between interrupt and proximity logic output (PS_MS). In logic-output
     * mode INT is low while a target is close and high once it is away; it cannot signal
     * ALS interrupts then.
     *
     * @param on true selects the logic-output mode
     * @throws IOException on bus error
     */
    fun setPsLogicOutput(on: Boolean) {
        setBit(REG_PS_CONF3_MS, PS_MS, on)
        logicOutput = on
    }

    /**
     * Read the ID register.
     *
     * @return ID word (0x0186)
     * @throws IOException on bus error
     */
    fun deviceId(): Int = readWord(REG_ID)

    /**
     * Read and clear the interrupt flags.
     *
     * @return INT_FLAG high byte (SOURCE_* bits and [FLAG_PROTECTION])
     * @throws IOException on bus error
     */
    fun status(): Int = readWord(REG_INT_FLAG) shr 8

    private fun setSources(source: Int, on: Boolean) {
        require(source != 0 && (source and (SOURCES_ALS or SOURCES_PS).inv()) == 0) {
            "source must be an OR of SOURCE_* constants"
        }
        check(!(on && (source and SOURCES_ALS) != 0 && logicOutput)) {
            "ALS interrupts are unavailable in logic-output mode"
        }
        if (source and SOURCES_ALS != 0) setBit(REG_ALS_CONF, ALS_INT_EN, on)
        var bits = 0
        if (source and SOURCE_PS_CLOSE != 0) bits = bits or PS_INT_CLOSE
        if (source and SOURCE_PS_AWAY != 0) bits = bits or PS_INT_AWAY
        if (bits != 0) update(REG_PS_CONF12, bits, if (on) bits else 0)
    }

    /**
     * Enable interrupt sources; either ALS source sets ALS_INT_EN (both), the PS sources
     * set the PS_INT close/away bits.
     *
     * @param source OR of SOURCE_* constants
     * @throws IllegalArgumentException on unknown bits
     * @throws IllegalStateException for ALS sources in logic-output mode
     * @throws IOException on bus error
     */
    fun enableInterrupt(source: Int) = setSources(source, true)

    /**
     * Disable interrupt sources; either ALS source clears ALS_INT_EN (both).
     *
     * @param source OR of SOURCE_* constants
     * @throws IllegalArgumentException on unknown bits
     * @throws IOException on bus error
     */
    fun disableInterrupt(source: Int) = setSources(source, false)

    /**
     * Read and clear INT_FLAG.
     *
     * @return pending SOURCE_* / [FLAG_PROTECTION] bits (0 if none)
     * @throws IOException on bus error
     */
    fun pollInterrupt(): Int = status()

    /**
     * Subscribe to INT assertions (falling edge). `callback(flags)` receives the INT_FLAG
     * byte as returned by [pollInterrupt], which also clears it. With a pin the handler
     * runs on the edge; without one a polling thread runs it every 100 ms.
     *
     * @param intPin overrides `connection.intPin()`, or null
     * @param callback called with the INT_FLAG byte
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
            pollThread = Thread({
                while (polling) {
                    handleInterrupt()
                    try {
                        Thread.sleep(POLL_PERIOD_MS)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }, "vcnl4040-poll").also {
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
            val flags = pollInterrupt()
            if (flags != 0) callback?.invoke(flags)
        } catch (ignored: IOException) {
            // bus error; wait for the next edge or tick rather than propagating
        }
    }
}
