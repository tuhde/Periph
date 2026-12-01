package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * PCF8573 full interface — extends [PCF8573Minimal] with the power-fail flag,
 * the flags byte, the alarm register, `NODA`, the `COMP` flag, time adjust,
 * prescaler reset, the leap-day write and the interrupt API. The `COMP`
 * output is high while the `COMP` flag is set; [onInterrupt] arms its rising
 * edge or falls back to a 1 s polling thread.
 *
 * @param connection configured I²C connection bound to 0x68–0x6B
 */
open class PCF8573Full(connection: RegisterConnection) : PCF8573Minimal(connection) {

    companion object {
        /** Flags byte bit — power failure (latched). */
        const val FLAG_POWF = 0x01
        /** Flags byte bit — alarm matched (`COMP`, latched). */
        const val FLAG_COMP = 0x02
        /** Flags byte bit — alarm compares hours and minutes only (`NODA`). */
        const val FLAG_NODA = 0x04
        /** Flags byte bit — level of the `SEC` output. */
        const val FLAG_SEC = 0x08
        /** Flags byte bit — level of the `MIN` output. */
        const val FLAG_MIN = 0x10
    }

    /**
     * Decoded flags byte.
     * @property noda the alarm compares hours and minutes only
     * @property comp the alarm matched since the flag was cleared
     * @property powf power failure since the last execute-address write
     * @property secLevel instantaneous level of the SEC output
     * @property minLevel instantaneous level of the MIN output
     */
    data class Flags(val noda: Boolean, val comp: Boolean, val powf: Boolean, val secLevel: Boolean, val minLevel: Boolean)

    @Volatile private var callback: ((Int) -> Unit)? = null
    private var intPin: InputPin? = null
    @Volatile private var polling = false
    private var pollThread: Thread? = null
    private val edgeHandler = EdgeHandler { handleEdge() }

    private fun readFlagsByte(): Int = connection.read(MP_FLAGS, 1)[0].toInt() and 0xFF

    /**
     * Read the power-fail flag `POWF`.
     * @return `true` after a power failure (the counters are then undefined)
     */
    fun powerFailed(): Boolean = readFlagsByte() and FLAG_POWF != 0

    /** Clear `POWF` by rewriting the current time counter unchanged. */
    fun clearPowerFailed() {
        val b = connection.read(MP_TIME, 4)
        connection.write(MP_TIME, b)
    }

    /**
     * Read and decode the flags byte (mode pointer `0x10`).
     * @return the decoded flags
     */
    fun readFlags(): Flags {
        val f = readFlagsByte()
        return Flags(f and FLAG_NODA != 0, f and FLAG_COMP != 0, f and FLAG_POWF != 0,
            f and FLAG_SEC != 0, f and FLAG_MIN != 0)
    }

    /**
     * Write the alarm register (`0x04`–`0x07`, auto-increment).
     * @param month 1–12
     * @param day 1–31
     * @param hour 0–23
     * @param minute 0–59
     * @throws IllegalArgumentException if a value is out of range (nothing is written)
     */
    fun setAlarm(month: Int, day: Int, hour: Int, minute: Int) = writeTime(MP_ALARM, month, day, hour, minute)

    /**
     * Read the alarm register.
     * @return the alarm time
     */
    fun getAlarm(): Time = readTime(MP_ALARM)

    /**
     * Select whether the alarm compares the date (`NODA`).
     * @param compareDate `true` resets NODA (`0x40`: month, day, hour and minute
     *   compared); `false` sets NODA (`0x50`: hours and minutes only, every day)
     */
    fun setCompareDate(compareDate: Boolean) = command(if (compareDate) MP_RESET_NODA else MP_SET_NODA)

    /**
     * Read the alarm flag `COMP`.
     * @return `true` if the alarm has matched since the flag was cleared
     */
    fun alarmFlag(): Boolean = readFlagsByte() and FLAG_COMP != 0

    /** Clear `COMP` (control `0x60`); the COMP output goes low. */
    fun clearAlarmFlag() = command(MP_RESET_COMP)

    /**
     * Round the time to the nearest minute (control `0x30`): seconds below 30
     * are reset without a carry, 30 or more carry into the minutes.
     */
    fun adjustTime() = command(MP_TIME_ADJUST)

    /** Restart the seconds count from 0 without a minute carry (control `0x20`). */
    fun resetPrescaler() = command(MP_RESET_PRESCALER)

    /**
     * Write only the days counter (execute address `0x02`), e.g. to insert
     * 29 February in a leap year.
     * @param day 1–31
     * @throws IllegalArgumentException if [day] is outside 1–31 (nothing is written)
     */
    fun setDay(day: Int) {
        check("day", day, 1, 31)
        connection.write(MP_TIME_DAYS, byteArrayOf(intToBcd(day).toByte()))
    }

    /**
     * Subscribe to alarm events on the COMP output (rising edge).
     *
     * @param callback called with the flags byte read when COMP was set
     * @param intPin COMP-line pin to arm, or `null` to force the 1 s polling fallback;
     *   defaults to `connection.intPin()`
     */
    fun onInterrupt(callback: (Int) -> Unit, intPin: InputPin? = connection.intPin()) {
        offInterrupt()
        this.callback = callback
        if (intPin != null) {
            this.intPin = intPin
            intPin.onEdge(edgeHandler, EdgeTrigger.RISING)
        } else {
            startPolling()
        }
    }

    /** Unsubscribe and stop delivery. */
    fun offInterrupt() {
        callback = null
        intPin?.offEdge(edgeHandler)
        intPin = null
        stopPolling()
    }

    private fun startPolling() {
        polling = true
        pollThread = Thread({
            while (polling) {
                handleEdge()
                try {
                    Thread.sleep(1000)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }, "pcf8573-poll").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopPolling() {
        polling = false
        pollThread?.interrupt()
        pollThread = null
    }

    private fun pollFlags(): Int {
        val flags = readFlagsByte()
        if (flags and FLAG_COMP == 0) return 0
        command(MP_RESET_COMP)
        return flags
    }

    private fun handleEdge() {
        try {
            val flags = pollFlags()
            if (flags != 0) callback?.invoke(flags)
        } catch (ignored: IOException) {
            // bus error; wait for the next edge/tick rather than propagating
        }
    }

    /**
     * Read the flags; if `COMP` is set, clear it.
     * @return `true` if the alarm had matched
     */
    fun pollInterrupt(): Boolean = pollFlags() != 0
}
