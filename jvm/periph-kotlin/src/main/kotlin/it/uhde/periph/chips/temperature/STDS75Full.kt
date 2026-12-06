package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * STDS75 full interface — extends [STDS75Minimal] with the raw value, the `CONF`
 * register, the resolution, the `TOS`/`THYS` limits, fault tolerance, polarity,
 * thermostat mode, shutdown/wake and the OS/INT interrupt API.
 *
 * Construction reads `CONF` once into a shadow copy; every configuration
 * change is a read-modify-write on that shadow so unrelated bits are
 * preserved.
 *
 * [onInterrupt] uses `connection.intPin()` if wired (edge direction follows
 * `POL`), otherwise a polling thread (one conversion time per poll) that reports the temperature
 * while [pollInterrupt] indicates an active alert state.
 *
 * @param connection configured I²C connection bound to the device (0x48–0x4F)
 */
class STDS75Full(connection: RegisterConnection) : STDS75Minimal(connection) {

    companion object {
        // CONF (0x01) bits.
        private const val CONF_SHUTDOWN = 0x01
        private const val CONF_M = 0x02
        private const val CONF_POL = 0x04
        private const val CONF_FT_SHIFT = 3
        private const val CONF_FT_MASK = 0x18
        private const val CONF_RC_SHIFT = 5
        private const val CONF_RC_MASK = 0x60
        private const val CONF_WRITABLE = 0x7F // bit 7 reserved, kept 0

        private const val LIMIT_LSB_C = 0.0625
        private const val LIMIT_MIN = -55.0
        private const val LIMIT_MAX = 125.0
        private val FAULTS = intArrayOf(1, 2, 4, 6)
        private val CONVERSION_TIMES_S = doubleArrayOf(0.15, 0.3, 0.6, 1.2)

        private fun encodeLimit(celsius: Double): Int {
            val steps = celsius.coerceIn(LIMIT_MIN, LIMIT_MAX) / LIMIT_LSB_C
            val counts = if (steps >= 0) (steps + 0.5).toInt() else -((-steps + 0.5).toInt())
            return (counts and 0xFFF) shl 4
        }
    }

    private val lock = Any()
    private var conf = 0
    private var alertActive = false

    private val edgeHandler = EdgeHandler { handleEdge() }
    @Volatile private var callback: ((Double) -> Unit)? = null
    private var intPin: InputPin? = null
    @Volatile private var polling = false
    private var pollThread: Thread? = null

    init {
        readConfig()
    }

    /** Read the raw signed 16-bit register value (temperature = raw / 256 °C). */
    fun readRaw(): Int = readRawCount()

    /** Read the `CONF` register (reset value 0x00) and refresh the shadow copy. */
    fun readConfig(): Int = synchronized(lock) {
        val value = connection.read(REG_CONF, 1)[0].toInt() and 0xFF
        conf = value and CONF_WRITABLE
        value
    }

    /**
     * Write the `CONF` register; the reserved bit 7 is forced to 0.
     *
     * @param value register value (`RC`, `FT`, `POL`, `M`, `SD`)
     */
    fun writeConfig(value: Int) = synchronized(lock) {
        val v = value and CONF_WRITABLE
        connection.write(REG_CONF, byteArrayOf(v.toByte()))
        conf = v
    }

    private fun updateConf(clear: Int, set: Int) = synchronized(lock) {
        writeConfig((conf and clear.inv()) or set)
    }

    private fun getLimit(reg: Int): Double = Register.toSigned(readWord(reg) shr 4, 12) * LIMIT_LSB_C

    /**
     * Set the over-temperature limit `TOS` (reset 80 °C).
     *
     * @param celsius limit in °C, rounded to 0.0625 °C and clamped to −55…+125 °C
     */
    fun setTos(celsius: Double) = writeWord(REG_TOS, encodeLimit(celsius))

    /** Read the over-temperature limit `TOS` in °C. */
    fun getTos(): Double = getLimit(REG_TOS)

    /**
     * Set the hysteresis limit `THYS` (reset 75 °C).
     *
     * @param celsius limit in °C, rounded to 0.0625 °C and clamped to −55…+125 °C
     */
    fun setThys(celsius: Double) = writeWord(REG_THYS, encodeLimit(celsius))

    /** Read the hysteresis limit `THYS` in °C. */
    fun getThys(): Double = getLimit(REG_THYS)

    /**
     * Set the temperature resolution (`RC1:RC0`). The conversion time follows the setting;
     * see [conversionTime].
     *
     * @param bits 9, 10, 11 or 12 (LSB 0.5 / 0.25 / 0.125 / 0.0625 °C)
     * @throws IllegalArgumentException if bits is not 9–12
     */
    fun setResolution(bits: Int) {
        require(bits in 9..12) { "bits must be 9..12" }
        updateConf(CONF_RC_MASK, (bits - 9) shl CONF_RC_SHIFT)
    }

    /** Read the configured resolution in bits (9–12); reads `CONF`. */
    fun getResolution(): Int = 9 + ((readConfig() and CONF_RC_MASK) shr CONF_RC_SHIFT)

    /**
     * Conversion time for the configured resolution (datasheet maximum), from the `CONF`
     * shadow; no bus access.
     *
     * @return 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 / 12 bit
     */
    fun conversionTime(): Double = synchronized(lock) {
        CONVERSION_TIMES_S[(conf and CONF_RC_MASK) shr CONF_RC_SHIFT]
    }

    /**
     * Set the number of consecutive faults that activate OS/INT (`FT1:FT0`).
     *
     * @param count 1, 2, 4 or 6 conversions
     * @throws IllegalArgumentException if count is not a supported value
     */
    fun setFaultTolerance(count: Int) {
        val code = FAULTS.indexOf(count)
        require(code >= 0) { "count must be 1, 2, 4 or 6" }
        updateConf(CONF_FT_MASK, code shl CONF_FT_SHIFT)
    }

    /**
     * Set the OS/INT output polarity (`POL`).
     *
     * @param activeHigh `true` for active high, `false` for active low (default)
     */
    fun setPolarity(activeHigh: Boolean) = updateConf(CONF_POL, if (activeHigh) CONF_POL else 0)

    /**
     * Select the thermostat mode (`M`).
     *
     * @param interrupt `true` for interrupt mode, `false` for comparator mode (default)
     */
    fun setThermostatMode(interrupt: Boolean) = updateConf(CONF_M, if (interrupt) CONF_M else 0)

    /** Enter shutdown mode (`SD` = 1); also clears an interrupt-mode alert. */
    fun shutdown() = updateConf(0, CONF_SHUTDOWN)

    /** Return to continuous conversion (`SD` = 0); the first result is available after one conversion time. */
    fun wake() = updateConf(CONF_SHUTDOWN, 0)

    /** `true` if the device is in shutdown mode (reads `CONF` bit 0). */
    fun isShutdown(): Boolean = readConfig() and CONF_SHUTDOWN != 0

    /**
     * Read the temperature and update the driver's alert model.
     *
     * Reads `TEMP` (which also clears an interrupt-mode alert), then `TOS`
     * and `THYS`. The model becomes active when the temperature exceeds
     * `TOS` and inactive again when it falls to or below `THYS`; the fault
     * tolerance is not modelled.
     *
     * @return `true` while the modelled alert state is active
     */
    fun pollInterrupt(): Boolean = synchronized(lock) {
        val t = readTemperature()
        if (t > getTos()) {
            alertActive = true
        } else if (t <= getThys()) {
            alertActive = false
        }
        alertActive
    }

    /**
     * Subscribe to OS/INT events. With a pin (default `connection.intPin()`) the
     * callback runs on every active edge (falling for active low, rising for
     * active high); with `null` a polling thread (one conversion time per poll) calls it while
     * [pollInterrupt] reports an active alert state.
     *
     * @param callback called with the temperature in °C
     * @param intPin OS/INT pin to arm, or `null` to force the polling fallback
     */
    fun onInterrupt(callback: (Double) -> Unit, intPin: InputPin? = connection.intPin()) {
        offInterrupt()
        this.callback = callback
        if (intPin != null) {
            val activeHigh = synchronized(lock) { conf and CONF_POL != 0 }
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
                    Thread.sleep((conversionTime() * 1000).toLong())
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@Thread
                }
            }
        }, "stds75-poll").apply {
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
