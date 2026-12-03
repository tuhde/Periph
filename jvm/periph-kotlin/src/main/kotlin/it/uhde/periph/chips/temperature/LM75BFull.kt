package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * LM75B full interface — extends [LM75BMinimal] with the raw count, the `Conf`
 * register, the `Tos`/`Thyst` thresholds, fault queue, OS polarity and mode,
 * shutdown/wake and the OS interrupt API.
 *
 * Construction reads `Conf` once into a shadow copy; every configuration
 * change is a read-modify-write on that shadow so unrelated bits are
 * preserved.
 *
 * [onInterrupt] uses `connection.intPin()` if wired (edge direction follows
 * `OS_POL`), otherwise a 1 s polling thread that reports the temperature
 * while [pollInterrupt] indicates an active OS state.
 *
 * @param connection configured I²C connection bound to the device (0x48–0x4F)
 */
class LM75BFull(connection: RegisterConnection) : LM75BMinimal(connection) {

    companion object {
        // Conf (0x01) bits.
        private const val CONF_SHUTDOWN = 0x01
        private const val CONF_OS_COMP_INT = 0x02
        private const val CONF_OS_POL = 0x04
        private const val CONF_OS_F_QUE_SHIFT = 3
        private const val CONF_OS_F_QUE_MASK = 0x18
        private const val CONF_WRITABLE = 0x1F // bits 7:5 reserved, kept 0

        private const val LIMIT_LSB_C = 0.5
        private const val LIMIT_MIN = -55.0
        private const val LIMIT_MAX = 125.0
        private val FAULTS = intArrayOf(1, 2, 4, 6)

        private fun encodeLimit(celsius: Double): Int {
            val steps = celsius.coerceIn(LIMIT_MIN, LIMIT_MAX) / LIMIT_LSB_C
            val counts = if (steps >= 0) (steps + 0.5).toInt() else -((-steps + 0.5).toInt())
            return (counts and 0x1FF) shl 7
        }
    }

    private val lock = Any()
    private var conf = 0
    private var osActive = false

    private val edgeHandler = EdgeHandler { handleEdge() }
    @Volatile private var callback: ((Double) -> Unit)? = null
    private var intPin: InputPin? = null
    @Volatile private var polling = false
    private var pollThread: Thread? = null

    init {
        readConfig()
    }

    /** Read the raw signed 11-bit count (temperature = count × 0.125 °C). */
    fun readRaw(): Int = readRawCount()

    /** Read the `Conf` register (reset value 0x00) and refresh the shadow copy. */
    fun readConfig(): Int = synchronized(lock) {
        val value = connection.read(REG_CONF, 1)[0].toInt() and 0xFF
        conf = value and CONF_WRITABLE
        value
    }

    /**
     * Write the `Conf` register; the reserved bits 7:5 are forced to 0.
     *
     * @param value register value (`OS_F_QUE`, `OS_POL`, `OS_COMP_INT`, `SHUTDOWN`)
     */
    fun writeConfig(value: Int) = synchronized(lock) {
        val v = value and CONF_WRITABLE
        connection.write(REG_CONF, byteArrayOf(v.toByte()))
        conf = v
    }

    private fun updateConf(clear: Int, set: Int) = synchronized(lock) {
        writeConfig((conf and clear.inv()) or set)
    }

    private fun getLimit(reg: Int): Double = Register.toSigned(readWord(reg) shr 7, 9) * LIMIT_LSB_C

    /**
     * Set the overtemperature shutdown threshold `Tos` (reset 80 °C).
     *
     * @param celsius threshold in °C, rounded to 0.5 °C and clamped to −55…+125 °C
     */
    fun setTos(celsius: Double) = writeWord(REG_TOS, encodeLimit(celsius))

    /** Read the overtemperature shutdown threshold `Tos` in °C. */
    fun getTos(): Double = getLimit(REG_TOS)

    /**
     * Set the hysteresis threshold `Thyst` (reset 75 °C).
     *
     * @param celsius threshold in °C, rounded to 0.5 °C and clamped to −55…+125 °C
     */
    fun setThyst(celsius: Double) = writeWord(REG_THYST, encodeLimit(celsius))

    /** Read the hysteresis threshold `Thyst` in °C. */
    fun getThyst(): Double = getLimit(REG_THYST)

    /**
     * Set the number of consecutive faults that activate OS (`OS_F_QUE`).
     *
     * @param count 1, 2, 4 or 6 conversions (100 ms each)
     * @throws IllegalArgumentException if count is not a supported value
     */
    fun setFaultQueue(count: Int) {
        val code = FAULTS.indexOf(count)
        require(code >= 0) { "count must be 1, 2, 4 or 6" }
        updateConf(CONF_OS_F_QUE_MASK, code shl CONF_OS_F_QUE_SHIFT)
    }

    /**
     * Set the OS output polarity (`OS_POL`).
     *
     * @param activeHigh `true` for active high, `false` for active low (default)
     */
    fun setOsPolarity(activeHigh: Boolean) = updateConf(CONF_OS_POL, if (activeHigh) CONF_OS_POL else 0)

    /**
     * Select the OS output mode (`OS_COMP_INT`).
     *
     * @param interrupt `true` for interrupt mode, `false` for comparator mode (default)
     */
    fun setOsMode(interrupt: Boolean) = updateConf(CONF_OS_COMP_INT, if (interrupt) CONF_OS_COMP_INT else 0)

    /** Enter shutdown mode (`SHUTDOWN` = 1); also resets an interrupt-mode OS output. */
    fun shutdown() = updateConf(0, CONF_SHUTDOWN)

    /** Return to normal mode (`SHUTDOWN` = 0); the next result is ready after ≤ 100 ms. */
    fun wake() = updateConf(CONF_SHUTDOWN, 0)

    /** `true` if the device is in shutdown mode (reads `Conf` bit 0). */
    fun isShutdown(): Boolean = readConfig() and CONF_SHUTDOWN != 0

    /**
     * Read the temperature and update the driver's OS model.
     *
     * Reads `Temp` (which also resets an interrupt-mode OS output), then `Tos`
     * and `Thyst`. The model becomes active when the temperature exceeds
     * `Tos` and inactive again when it falls to or below `Thyst`; the fault
     * queue is not modelled.
     *
     * @return `true` while the modelled OS state is active
     */
    fun pollInterrupt(): Boolean = synchronized(lock) {
        val t = readTemperature()
        if (t > getTos()) {
            osActive = true
        } else if (t <= getThyst()) {
            osActive = false
        }
        osActive
    }

    /**
     * Subscribe to OS events. With a pin (default `connection.intPin()`) the
     * callback runs on every active edge (falling for active low, rising for
     * active high); with `null` a 1 s polling thread calls it while
     * [pollInterrupt] reports an active OS state.
     *
     * @param callback called with the temperature in °C
     * @param intPin OS pin to arm, or `null` to force the polling fallback
     */
    fun onInterrupt(callback: (Double) -> Unit, intPin: InputPin? = connection.intPin()) {
        offInterrupt()
        this.callback = callback
        if (intPin != null) {
            val activeHigh = synchronized(lock) { conf and CONF_OS_POL != 0 }
            this.intPin = intPin
            intPin.onEdge(edgeHandler, if (activeHigh) EdgeTrigger.RISING else EdgeTrigger.FALLING)
        } else {
            startPolling()
        }
    }

    /** Unsubscribe and stop delivery. */
    fun offInterrupt() {
        callback = null
        intPin?.offEdge(edgeHandler)
        intPin = null
        polling = false
        pollThread?.interrupt()
        pollThread = null
    }

    private fun startPolling() {
        polling = true
        pollThread = Thread({
            while (polling) {
                try {
                    val active = pollInterrupt()
                    val cb = callback
                    if (active && cb != null) cb(readTemperature())
                } catch (_: IOException) {
                    // bus error; retry on the next tick
                }
                try {
                    Thread.sleep(1000)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@Thread
                }
            }
        }, "lm75b-poll").apply {
            isDaemon = true
            start()
        }
    }

    private fun handleEdge() {
        try {
            val t = readTemperature()
            callback?.invoke(t)
        } catch (_: IOException) {
            // bus error; wait for the next edge rather than propagating
        }
    }
}
