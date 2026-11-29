package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection

/**
 * DS1371 full driver — extends [Ds1371Minimal] with oscillator control, the square wave, the
 * periodic alarm, the watchdog, the 3-byte RAM and the Level-2 interrupt API.
 *
 * `SQW/INT` is either the square wave (`INTCN`=0) or the interrupt (`INTCN`=1); [setSquareWave]
 * and the alarm/watchdog/interrupt methods switch it, whichever call happens last wins.
 * [onInterrupt] uses `connection.intPin()` (or an explicit override) if wired, otherwise a 5 ms
 * polling thread.
 *
 * @param connection configured I²C connection bound to address 0x68
 */
class Ds1371Full(connection: RegisterConnection) : Ds1371Minimal(connection) {

    companion object {
        /** Interrupt source: periodic alarm (`WD/ALM`=0, one-second tick). */
        const val SOURCE_ALARM = 0x01
        /** Interrupt source: watchdog timeout (`WD/ALM`=1, 1/4096 s tick, 250 ms pulse). */
        const val SOURCE_WATCHDOG = 0x02
        /** `STATUS` bit 7 — oscillator stop flag. */
        const val STATUS_OSC_STOP = 0x80
        /** `STATUS` bit 0 — alarm/watchdog flag. */
        const val STATUS_ALARM = 0x01
        /** Largest value of the 24-bit watchdog/alarm counter. */
        const val COUNTER_MAX = 0xFFFFFF
        /** Size of the counter RAM in bytes. */
        const val RAM_SIZE = 3

        private const val CTRL_EOSC = 0x80
        private const val CTRL_WACE = 0x40
        private const val CTRL_WDALM = 0x20
        private const val CTRL_INTCN = 0x08
        private const val CTRL_RS = 0x06
        private const val CTRL_AIE = 0x01

        private fun checkSource(source: Int) {
            require(source == SOURCE_ALARM || source == SOURCE_WATCHDOG) {
                "source must be SOURCE_ALARM or SOURCE_WATCHDOG"
            }
        }
    }

    @Volatile private var callback: ((Int) -> Unit)? = null
    private var intPin: InputPin? = null
    @Volatile private var polling: Boolean = false
    private var pollThread: Thread? = null
    /** Fixed handler instance so offEdge() removes exactly what onEdge() registered. */
    private val edgeHandler = EdgeHandler { handleEdge() }

    private fun readReg(reg: Int): Int = connection.read(reg, 1)[0].toInt() and 0xFF

    private fun writeReg(reg: Int, value: Int) {
        connection.write(reg, byteArrayOf(value.toByte()))
    }

    private fun writeCounter(value: Int) {
        connection.write(REG_WDALM0, byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte()))
    }

    /**
     * Report the oscillator stop flag.
     *
     * @return `true` if the oscillator is or was stopped since `OSF` was last cleared; the
     *   counter is then not valid
     */
    fun oscillatorStopped(): Boolean = readReg(REG_STATUS) and STAT_OSF != 0

    /** Clear `OSF` (`AF` is left unchanged). */
    fun clearOscillatorFlag() {
        writeReg(REG_STATUS, STAT_AF)
    }

    /** Start the oscillator (`EOSC`=0). */
    fun startOscillator() {
        writeReg(REG_CONTROL, readReg(REG_CONTROL) and CTRL_EOSC.inv())
    }

    /** Stop the oscillator (`EOSC`=1) for low-power standby; the counter halts and `OSF` is set. */
    fun stopOscillator() {
        writeReg(REG_CONTROL, readReg(REG_CONTROL) or CTRL_EOSC)
    }

    /**
     * Output a square wave on `SQW/INT`, or turn it off.
     *
     * @param frequencyHz 1, 4096, 8192 or 32768 (`INTCN`=0, `RS2:RS1`); `null` selects the
     *   interrupt mode with `AIE`=0 so the pin stays high impedance
     * @throws IllegalArgumentException for any other frequency (nothing is written)
     */
    fun setSquareWave(frequencyHz: Int?) {
        if (frequencyHz == null) {
            writeReg(REG_CONTROL, (readReg(REG_CONTROL) or CTRL_INTCN) and CTRL_AIE.inv())
            return
        }
        val rs = when (frequencyHz) {
            1 -> 0x00
            4096 -> 0x02
            8192 -> 0x04
            32768 -> 0x06
            else -> throw IllegalArgumentException("frequencyHz must be 1, 4096, 8192, 32768 or null")
        }
        writeReg(REG_CONTROL, (readReg(REG_CONTROL) and (CTRL_INTCN or CTRL_RS).inv()) or rs)
    }

    /**
     * Start the periodic alarm: `AF` is set every [seconds] seconds. Clears `WACE` and `WD/ALM`,
     * writes the 24-bit value, then sets `WACE`=1. With [enableInterrupt] also sets
     * `INTCN`=`AIE`=1 (`SQW/INT` low until `AF` is cleared), otherwise `AIE`=0.
     *
     * @param seconds alarm period, 1–16777215
     * @param enableInterrupt drive `SQW/INT` on the alarm
     * @throws IllegalArgumentException if seconds is out of range (nothing is written)
     */
    fun setAlarm(seconds: Int, enableInterrupt: Boolean = true) {
        checkRange("seconds", seconds.toLong(), 1, COUNTER_MAX.toLong())
        var control = readReg(REG_CONTROL) and (CTRL_WACE or CTRL_WDALM).inv()
        writeReg(REG_CONTROL, control)
        writeCounter(seconds)
        control = control or CTRL_WACE
        control = if (enableInterrupt) control or CTRL_INTCN or CTRL_AIE else control and CTRL_AIE.inv()
        writeReg(REG_CONTROL, control)
    }

    /**
     * Arm the watchdog: timeout = [ticks] / 4096 s. Clears `WACE`, sets `WD/ALM`, writes the
     * 24-bit value (`WDS` must be low meanwhile), then toggles `WACE` 0 → 1 with
     * `INTCN`=`AIE`=1. On timeout `AF` is set and `SQW/INT` pulses low for 250 ms. Keep it alive
     * with [feedWatchdog] or a rising edge on `WDS`.
     *
     * @param ticks timeout in 1/4096 s ticks, 1–16777215
     * @throws IllegalArgumentException if ticks is out of range (nothing is written)
     */
    fun setWatchdog(ticks: Int) {
        checkRange("ticks", ticks.toLong(), 1, COUNTER_MAX.toLong())
        val control = (readReg(REG_CONTROL) and CTRL_WACE.inv()) or CTRL_WDALM
        writeReg(REG_CONTROL, control)
        writeCounter(ticks)
        writeReg(REG_CONTROL, control or CTRL_WACE or CTRL_INTCN or CTRL_AIE)
    }

    /** Reload and restart the watchdog by reading one counter byte. */
    fun feedWatchdog() {
        readReg(REG_WDALM0)
    }

    /**
     * Read the 24-bit watchdog/alarm counter seed. Reading the counter reloads it, so in
     * watchdog mode this also feeds the watchdog.
     *
     * @return counter value (seconds in alarm mode, 1/4096 s ticks in watchdog mode)
     */
    fun getWatchdog(): Int {
        val b = connection.read(REG_WDALM0, 3)
        return (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8) or ((b[2].toInt() and 0xFF) shl 16)
    }

    /** Stop the alarm or watchdog (`WACE`=0, `AIE`=0). */
    fun disableAlarm() {
        writeReg(REG_CONTROL, readReg(REG_CONTROL) and (CTRL_WACE or CTRL_AIE).inv())
    }

    /**
     * Report the alarm/watchdog flag.
     *
     * @return `true` when the counter reached zero (`AF`=1)
     */
    fun alarmFlag(): Boolean = readReg(REG_STATUS) and STAT_AF != 0

    /** Clear `AF` (`OSF` is written back unchanged); a watchdog pulse is not shortened. */
    fun clearAlarmFlag() {
        writeReg(REG_STATUS, readReg(REG_STATUS) and STAT_OSF)
    }

    /**
     * Read the three watchdog/alarm bytes as RAM (only meaningful while `WACE`=0).
     *
     * @return 3 bytes
     */
    fun readRam(): ByteArray = connection.read(REG_WDALM0, RAM_SIZE)

    /**
     * Write the three watchdog/alarm bytes as RAM in one transaction (only while `WACE`=0).
     *
     * @param data exactly 3 bytes
     * @throws IllegalArgumentException if data is not 3 bytes long (nothing is written)
     */
    fun writeRam(data: ByteArray) {
        require(data.size == RAM_SIZE) { "data must be 3 bytes" }
        connection.write(REG_WDALM0, data)
    }

    /**
     * Read the `CONTROL` register.
     *
     * @return raw `CONTROL` byte (`EOSC` bit 7, `WACE` 6, `WD/ALM` 5, `INTCN` 3, `RS2:RS1` 2:1,
     *   `AIE` 0)
     */
    fun getControl(): Int = readReg(REG_CONTROL)

    /**
     * Subscribe to alarm/watchdog interrupts (falling edge on `SQW/INT`).
     *
     * @param callback called with the pre-clear `STATUS` byte when `AF` was set
     * @param intPin INT-line pin to arm, or `null` to force the 5 ms polling fallback
     */
    fun onInterrupt(callback: (Int) -> Unit, intPin: InputPin? = connection.intPin()) {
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
                    Thread.sleep(5)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }, "ds1371-poll").also {
            it.isDaemon = true
            it.start()
        }
    }

    private fun stopPolling() {
        polling = false
        pollThread?.interrupt()
        pollThread = null
    }

    private fun handleEdge() {
        try {
            val status = pollInterrupt()
            if (status and STATUS_ALARM != 0) callback?.invoke(status)
        } catch (e: java.io.IOException) {
            // bus error; wait for the next edge/tick rather than propagating
        }
    }

    /**
     * Read `STATUS` and clear `AF` if it is set.
     *
     * @return the pre-clear `STATUS` byte; mask with [STATUS_ALARM] / [STATUS_OSC_STOP]
     */
    fun pollInterrupt(): Int {
        val status = readReg(REG_STATUS)
        if (status and STAT_AF != 0) writeReg(REG_STATUS, status and STAT_OSF)
        return status
    }

    /**
     * Select the counter mode for [source], set `INTCN`=`AIE`=1 and toggle `WACE` 0 → 1 so a
     * value written earlier by [setAlarm] / [setWatchdog] runs.
     *
     * @param source [SOURCE_ALARM] or [SOURCE_WATCHDOG]
     * @throws IllegalArgumentException for any other value (nothing is written)
     */
    fun enableInterrupt(source: Int) {
        checkSource(source)
        var control = readReg(REG_CONTROL) and (CTRL_WACE or CTRL_WDALM).inv()
        if (source == SOURCE_WATCHDOG) control = control or CTRL_WDALM
        writeReg(REG_CONTROL, control)
        writeReg(REG_CONTROL, control or CTRL_WACE or CTRL_INTCN or CTRL_AIE)
    }

    /**
     * Disable the alarm/watchdog interrupt (`AIE`=`WACE`=`INTCN`=0); `SQW/INT` returns to the
     * square wave.
     *
     * @param source [SOURCE_ALARM] or [SOURCE_WATCHDOG]
     * @throws IllegalArgumentException for any other value (nothing is written)
     */
    fun disableInterrupt(source: Int) {
        checkSource(source)
        writeReg(REG_CONTROL, readReg(REG_CONTROL) and (CTRL_AIE or CTRL_WACE or CTRL_INTCN).inv())
    }
}
