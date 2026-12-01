package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.RegisterConnection
import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import java.io.IOException

/**
 * PCF8563 full driver — extends [PCF8563Minimal] with the voltage-low flag,
 * clock stop/start, the minute/hour/day/weekday alarm, the countdown timer,
 * programmable `CLKOUT`, the century bit, the alarm/timer flags and the
 * interrupt API.
 *
 * The `INT` pin is open-drain and active-low; `CLKOUT` is a separate pin.
 * [onInterrupt] uses `connection.intPin()` if wired, otherwise a 1 s polling
 * thread.
 *
 * @param connection configured I²C connection bound to address 0x51
 */
open class PCF8563Full(connection: RegisterConnection) : PCF8563Minimal(connection) {

    companion object {
        /** Interrupt source: all enabled alarm fields matched (`AF`). */
        const val SOURCE_ALARM = 0x08
        /** Interrupt source: countdown period ended (`TF`). */
        const val SOURCE_TIMER = 0x04

        // Control_status_1 (0x00) bits.
        private const val CS1_STOP = 0x20
        private const val CS1_TESTC = 0x08

        // Control_status_2 (0x01) bits; bits 7:5 must be written 0.
        private const val CS2_TI_TP = 0x10
        private const val CS2_AF = 0x08
        private const val CS2_TF = 0x04
        private const val CS2_AIE = 0x02
        private const val CS2_TIE = 0x01
        private const val CS2_FLAGS = 0x0C // AF|TF: write 0 clears, 1 keeps
        private const val CS2_CONFIG = 0x13 // TI_TP|AIE|TIE

        private const val VL = 0x80
        private const val CENTURY = 0x80
        private const val ALARM_AE = 0x80
        private const val CLKOUT_FE = 0x80
        private const val TIMER_TE = 0x80
        private const val TIMER_TD_1_60HZ = 0x03
    }

    /** Timer source clock (`TD` encoding). */
    enum class SourceClock(internal val bits: Int) {
        /** 4.096 kHz — 244 µs … 62.256 ms. */
        HZ_4096(0x00),
        /** 64 Hz — 15.625 ms … 3.984 s. */
        HZ_64(0x01),
        /** 1 Hz — 1 s … 255 s. */
        HZ_1(0x02),
        /** 1/60 Hz — 1 min … 4 h 15 min. */
        HZ_1_60(0x03),
    }

    /**
     * Alarm configuration; a `null` field is disabled (ignored in the match).
     * The alarm fires when every enabled field matches (minute resolution).
     *
     * @property minute 0–59, or `null`
     * @property hour 0–23, or `null`
     * @property day day of month 1–31, or `null`
     * @property weekday 0 (Sunday) – 6 (Saturday), or `null`
     */
    data class Alarm(
        val minute: Int? = null, val hour: Int? = null,
        val day: Int? = null, val weekday: Int? = null,
    )

    @Volatile private var callback: ((Int) -> Unit)? = null
    private var intPin: InputPin? = null
    @Volatile private var polling = false
    private var pollThread: Thread? = null

    /** Fixed edge handler instance so offEdge() removes exactly what onEdge() registered. */
    private val edgeHandler = EdgeHandler { handleEdge() }

    /** Keep STOP and TESTC; TEST1 and the N bits are written 0. */
    private fun updateControl1(clearMask: Int, setBits: Int) {
        val reg = readReg(REG_CONTROL_STATUS_1) and (CS1_STOP or CS1_TESTC)
        writeReg(REG_CONTROL_STATUS_1, (reg and clearMask.inv()) or setBits)
    }

    /** AF and TF are written 1 (unchanged) unless listed in [clearFlags]. */
    private fun updateControl2(clearMask: Int, setBits: Int, clearFlags: Int = 0) {
        val reg = readReg(REG_CONTROL_STATUS_2) and CS2_CONFIG
        val value = (reg and clearMask.inv()) or setBits
        writeReg(REG_CONTROL_STATUS_2, value or (CS2_FLAGS and clearFlags.inv()))
    }

    /**
     * Read the voltage-low flag.
     *
     * @return `true` if clock integrity is guaranteed (`VL`=0); `false` after
     *   power-up, a brown-out or an oscillator stop
     */
    fun clockValid(): Boolean = readReg(REG_VL_SECONDS) and VL == 0

    /** Clear `VL` without changing the time (the seconds value is rewritten unchanged). */
    fun clearVl() {
        writeReg(REG_VL_SECONDS, readReg(REG_VL_SECONDS) and 0x7F)
    }

    /** Stop the RTC divider chain (`STOP`=1); `CLKOUT` at 32.768 kHz stays available. */
    fun stop() = updateControl1(0, CS1_STOP)

    /** Release the RTC divider chain (`STOP`=0); the first increment follows within one 8.192 kHz cycle. */
    fun start() = updateControl1(CS1_STOP, 0)

    /**
     * Write the alarm registers (`0x09`–`0x0C`) and clear `AF`. `null` fields
     * are disabled (`AE_x`=1).
     *
     * @param alarm alarm configuration
     */
    fun setAlarm(alarm: Alarm) {
        writeBurst(
            REG_MINUTE_ALARM,
            alarm.minute?.let { intToBcd(it) and 0x7F } ?: ALARM_AE,
            alarm.hour?.let { intToBcd(it) and 0x3F } ?: ALARM_AE,
            alarm.day?.let { intToBcd(it) and 0x3F } ?: ALARM_AE,
            alarm.weekday?.let { it and 0x07 } ?: ALARM_AE,
        )
        updateControl2(0, 0, CS2_AF)
    }

    /**
     * Decode the alarm registers (`0x09`–`0x0C`).
     *
     * @return the alarm; disabled fields are `null`
     */
    fun getAlarm(): Alarm {
        val b = readBurst(REG_MINUTE_ALARM, 4).map { it.toInt() and 0xFF }
        fun field(v: Int, mask: Int): Int? = if (v and 0x80 != 0) null else bcdToInt(v and mask)
        return Alarm(
            minute = field(b[0], 0x7F),
            hour = field(b[1], 0x3F),
            day = field(b[2], 0x3F),
            weekday = if (b[3] and 0x80 != 0) null else b[3] and 0x07,
        )
    }

    /** Disable all four alarm fields (`AE_x`=1) and the alarm interrupt (`AIE`=0). */
    fun disableAlarm() {
        writeBurst(REG_MINUTE_ALARM, ALARM_AE, ALARM_AE, ALARM_AE, ALARM_AE)
        updateControl2(CS2_AIE, 0)
    }

    /**
     * Configure and start the countdown timer: stops it, loads the value,
     * then sets the source clock and `TE`. `TF` is set at the end of every
     * period (value / source clock). Does not set `TIE` — use
     * [enableInterrupt] with [SOURCE_TIMER].
     *
     * @param value countdown value, 1–255 (otherwise [IllegalArgumentException])
     * @param sourceClock timer tick frequency
     * @param pulsed `INT` pulses per period (`TI_TP`=1) instead of following `TF`
     */
    fun configureTimer(value: Int, sourceClock: SourceClock, pulsed: Boolean = false) {
        require(value in 1..255) { "value must be 1-255" }
        writeReg(REG_TIMER_CONTROL, sourceClock.bits)
        writeReg(REG_TIMER, value)
        updateControl2(CS2_TI_TP, if (pulsed) CS2_TI_TP else 0)
        writeReg(REG_TIMER_CONTROL, TIMER_TE or sourceClock.bits)
    }

    /** Stop the timer (`TE`=0) and select the 1/60 Hz source for power saving. */
    fun disableTimer() = writeReg(REG_TIMER_CONTROL, TIMER_TD_1_60HZ)

    /**
     * Read the live countdown value (read until two consecutive reads agree).
     *
     * @return current counter value, 0–255
     */
    fun readTimer(): Int {
        var prev = readReg(REG_TIMER)
        while (true) {
            val cur = readReg(REG_TIMER)
            if (cur == prev) return cur
            prev = cur
        }
    }

    /**
     * Drive `CLKOUT`, or disable it.
     *
     * @param frequencyHz 32768, 1024, 32 or 1 Hz, or `null` to disable (high
     *   impedance); any other value throws [IllegalArgumentException]
     */
    fun setClockOutput(frequencyHz: Int?) {
        val value = when (frequencyHz) {
            null -> 0x00
            32768 -> CLKOUT_FE
            1024 -> CLKOUT_FE or 0x01
            32 -> CLKOUT_FE or 0x02
            1 -> CLKOUT_FE or 0x03
            else -> throw IllegalArgumentException("frequencyHz must be 32768, 1024, 32, 1 or null")
        }
        writeReg(REG_CLKOUT_CONTROL, value)
    }

    /**
     * Write the century bit `C` (bit 7 of `Century_months`); the chip toggles
     * it at the 99 → 00 rollover.
     *
     * @param value 0 or 1
     */
    fun setCentury(value: Int) {
        val reg = readReg(REG_CENTURY_MONTHS) and 0x1F
        writeReg(REG_CENTURY_MONTHS, reg or (if (value != 0) CENTURY else 0))
    }

    /**
     * Read the alarm flag `AF`.
     *
     * @return `true` if the alarm has matched since the flag was cleared
     */
    fun alarmFlag(): Boolean = readReg(REG_CONTROL_STATUS_2) and CS2_AF != 0

    /**
     * Read the timer flag `TF`.
     *
     * @return `true` if a countdown period has ended since the flag was cleared
     */
    fun timerFlag(): Boolean = readReg(REG_CONTROL_STATUS_2) and CS2_TF != 0

    /** Clear `AF` (written 0; `TF` is written 1 and stays unchanged). */
    fun clearAlarmFlag() = updateControl2(0, 0, CS2_AF)

    /** Clear `TF` (written 0; `AF` is written 1 and stays unchanged). */
    fun clearTimerFlag() = updateControl2(0, 0, CS2_TF)

    /**
     * Subscribe to interrupts on the INT pin (falling edge), or a 1 s
     * polling thread when no pin is available.
     *
     * @param callback called with the AF/TF bitmask ([SOURCE_ALARM] / [SOURCE_TIMER])
     * @param intPin INT-line pin to arm; defaults to `connection.intPin()`, `null` forces polling
     */
    fun onInterrupt(callback: (Int) -> Unit, intPin: InputPin? = connection.intPin()) {
        offInterrupt()
        this.callback = callback
        if (intPin != null) {
            this.intPin = intPin
            intPin.onEdge(edgeHandler, EdgeTrigger.FALLING)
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
        }, "pcf8563-poll").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopPolling() {
        polling = false
        pollThread?.interrupt()
        pollThread = null
    }

    private fun handleEdge() {
        try {
            val flags = pollInterrupt()
            if (flags != 0) callback?.invoke(flags)
        } catch (ignored: IOException) {
            // bus error; wait for the next edge/tick rather than propagating
        }
    }

    /**
     * Read `Control_status_2`, clear the reported `AF`/`TF` flags (`TI_TP`,
     * `AIE` and `TIE` preserved) and return them.
     *
     * @return [SOURCE_ALARM] and/or [SOURCE_TIMER] (0 if none)
     */
    fun pollInterrupt(): Int {
        val reg = readReg(REG_CONTROL_STATUS_2)
        val flags = reg and CS2_FLAGS
        if (flags != 0) {
            // Write 0 only to the flags seen set, 1 to the other.
            writeReg(REG_CONTROL_STATUS_2, (reg and CS2_CONFIG) or (CS2_FLAGS and flags.inv()))
        }
        return flags
    }

    private fun enableBits(source: Int): Int =
        (if (source and SOURCE_ALARM != 0) CS2_AIE else 0) or (if (source and SOURCE_TIMER != 0) CS2_TIE else 0)

    /**
     * Enable one or more interrupt sources (`AIE` / `TIE`).
     *
     * @param source bitwise OR of [SOURCE_ALARM] and [SOURCE_TIMER]
     */
    fun enableInterrupt(source: Int) = updateControl2(0, enableBits(source))

    /**
     * Disable one or more interrupt sources (`AIE` / `TIE`).
     *
     * @param source bitwise OR of [SOURCE_ALARM] and [SOURCE_TIMER]
     */
    fun disableInterrupt(source: Int) = updateControl2(enableBits(source), 0)
}
