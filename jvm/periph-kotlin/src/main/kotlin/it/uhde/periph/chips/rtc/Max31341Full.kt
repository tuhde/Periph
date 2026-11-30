package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException
import kotlin.math.abs

/**
 * MAX31341 full driver — extends [Max31341Minimal] with the oscillator flag and control, both
 * alarms, the countdown timer, square wave and external clock, the comparator / power
 * management / trickle charger, the `D1` input, the bus timeout, data retention, the RAM and the
 * interrupt API.
 *
 * `Int_status_reg` clears all flags on a read; the driver keeps flags it has read but not yet
 * reported, so [oscillatorStopped], [alarmFlag] and [pollInterrupt] / [clearFlags] never lose a
 * flag to one another. [onInterrupt] uses `connection.intPin()` (or an explicit override) if
 * wired, otherwise a 5 ms polling thread.
 *
 * @param connection configured I²C connection bound to address 0x69
 * @throws IOException on bus error or if `REVID` is not 0x1
 */
class Max31341Full(connection: RegisterConnection) : Max31341Minimal(connection) {

    /**
     * Alarm fields; `null` masks a field. [day] (weekday 1–7) and [date] (1–31) are exclusive;
     * alarm 2 has no [second].
     */
    data class Alarm(
        val second: Int? = null,
        val minute: Int? = null,
        val hour: Int? = null,
        val day: Int? = null,
        val date: Int? = null,
    )

    companion object {
        /** Interrupt source: alarm 1 match. */
        const val SOURCE_ALARM1 = 0x01
        /** Interrupt source: alarm 2 match. */
        const val SOURCE_ALARM2 = 0x02
        /** Interrupt source: countdown timer reached zero. */
        const val SOURCE_TIMER = 0x04
        /** Interrupt source: edge on `D1`. */
        const val SOURCE_DIGITAL = 0x10
        /** Interrupt source: `AIN` crossed the threshold (power-fail flag in power-management mode). */
        const val SOURCE_ANALOG = 0x20
        /** Status bit 7 — external clock out of range. */
        const val STATUS_LOSS_OF_SIGNAL = 0x80
        /** Status bit 6 — oscillator stopped. */
        const val STATUS_OSC_STOP = 0x40
        /** Size of the RAM in bytes. */
        const val RAM_SIZE = 64

        private const val SOURCE_MASK = 0x37
        private const val POL_AIP = 0x40
        private const val POL_EIP1 = 0x20
        private const val TMR_TPAUSE = 0x20
        private const val TMR_TE = 0x10
        private const val TMR_TRPT = 0x04
        private const val SYNC_EXT_1HZ = 0x00
        private const val SYNC_EXT_FAST = 0x01
        private const val SYNC_INTERNAL = 0x02
        private const val TRICKLE_DIODE = 0x04
        private val THRESHOLDS = doubleArrayOf(1.3, 1.7, 2.0, 2.2)

        private fun alarmSource(index: Int): Int {
            require(index == 1 || index == 2) { "index must be 1 or 2" }
            return if (index == 1) SOURCE_ALARM1 else SOURCE_ALARM2
        }

        private fun checkSource(source: Int) {
            require(source != 0 && source and SOURCE_MASK.inv() == 0) {
                "source must be a combination of SOURCE_* constants"
            }
        }

        private fun field(raw: Int, mask: Int): Int? = if (raw and 0x80 != 0) null else bcdToInt(raw and mask)
    }

    private var pending = 0
    @Volatile private var callback: ((Int) -> Unit)? = null
    private var intPin: InputPin? = null
    @Volatile private var polling: Boolean = false
    private var pollThread: Thread? = null
    private val edgeHandler = EdgeHandler { handleEdge() }

    @Synchronized
    private fun readStatus(): Int {
        pending = pending or readReg(REG_INT_STATUS)
        return pending
    }

    @Synchronized
    private fun takeFlag(mask: Int): Boolean {
        val flag = readStatus() and mask != 0
        pending = pending and mask.inv()
        return flag
    }

    /**
     * Report (and consume) the oscillator stop flag `OSF`.
     *
     * @return `true` if the oscillator stopped since the flag was last reported
     * @throws IOException on bus error
     */
    fun oscillatorStopped(): Boolean = takeFlag(STATUS_OSC_STOP)

    /**
     * Start the oscillator (`OSCONZ`=0).
     *
     * @throws IOException on bus error
     */
    fun startOscillator() = updateReg(REG_CONFIG1, CFG1_OSCONZ, 0)

    /**
     * Stop the oscillator (`OSCONZ`=1); the clock stops counting.
     *
     * @throws IOException on bus error
     */
    fun stopOscillator() = updateReg(REG_CONFIG1, 0, CFG1_OSCONZ)

    /**
     * Reset the digital block (`SWRSTN` 0 → 1), keeping `Config_reg1`.
     *
     * @throws IOException on bus error
     */
    fun softReset() {
        val cfg1 = readReg(REG_CONFIG1)
        writeReg(REG_CONFIG1, cfg1 and CFG1_SWRSTN.inv())
        writeReg(REG_CONFIG1, cfg1 or CFG1_SWRSTN)
    }

    /**
     * Program alarm 1 or 2 and enable its flag/interrupt (`A1IE`/`A2IE`=1).
     *
     * Only the datasheet's rate-table combinations are accepted: the given fields must be a
     * contiguous run from the lowest one (`second` for alarm 1, `minute` for alarm 2); all
     * `null` = every second (alarm 1) / every minute (alarm 2).
     *
     * @param index 1 or 2
     * @param alarm the fields
     * @throws IllegalArgumentException on a bad index, range or combination (nothing is written)
     * @throws IOException on bus error
     */
    fun setAlarm(index: Int, alarm: Alarm) {
        val src = alarmSource(index)
        require(!(index == 2 && alarm.second != null)) { "alarm 2 has no seconds" }
        require(alarm.day == null || alarm.date == null) { "give day or date, not both" }
        alarm.second?.let { checkRange("second", it.toLong(), 0, 59) }
        alarm.minute?.let { checkRange("minute", it.toLong(), 0, 59) }
        alarm.hour?.let { checkRange("hour", it.toLong(), 0, 23) }
        alarm.day?.let { checkRange("day", it.toLong(), 1, 7) }
        alarm.date?.let { checkRange("date", it.toLong(), 1, 31) }
        val all = listOf(alarm.second, alarm.minute, alarm.hour, alarm.day ?: alarm.date)
        val fields = if (index == 1) all else all.drop(1)
        var masked = false
        for (f in fields) {
            if (f == null) masked = true
            else require(!masked) { "unsupported alarm combination: fields must be given from the lowest up" }
        }
        val regs = ByteArray(fields.size) { i ->
            val v = fields[i]
            when {
                v == null -> 0x80
                i == fields.size - 1 -> (if (alarm.day != null) 0x40 else 0x00) or intToBcd(v)
                else -> intToBcd(v)
            }.toByte()
        }
        connection.write(if (index == 1) REG_ALM1_SEC else REG_ALM2_MIN, regs)
        updateReg(REG_INT_EN, 0, src)
    }

    /**
     * Decode the alarm registers.
     *
     * @param index 1 or 2
     * @return the fields; masked fields (and alarm 2's `second`) are `null`
     * @throws IllegalArgumentException for a bad index
     * @throws IOException on bus error
     */
    fun getAlarm(index: Int): Alarm {
        alarmSource(index)
        val r = if (index == 1) connection.read(REG_ALM1_SEC, 4) else connection.read(REG_ALM2_MIN, 3)
        val b = IntArray(4) { 0x80 }
        r.forEachIndexed { i, v -> b[4 - r.size + i] = v.toInt() and 0xFF }
        val dd = field(b[3], 0x3F)
        val dy = b[3] and 0x40 != 0
        return Alarm(field(b[0], 0x7F), field(b[1], 0x7F), field(b[2], 0x3F), if (dy) dd else null, if (dy) null else dd)
    }

    /**
     * Disable an alarm's interrupt and flag (`A1IE`/`A2IE`=0).
     *
     * @param index 1 or 2
     * @throws IllegalArgumentException for a bad index
     * @throws IOException on bus error
     */
    fun disableAlarm(index: Int) = updateReg(REG_INT_EN, alarmSource(index), 0)

    /**
     * Report (and consume) an alarm flag `A1F`/`A2F`.
     *
     * @param index 1 or 2
     * @return `true` if the alarm matched since the flag was last reported
     * @throws IllegalArgumentException for a bad index
     * @throws IOException on bus error
     */
    fun alarmFlag(index: Int): Boolean = takeFlag(alarmSource(index))

    /**
     * Read `Int_status_reg` (clearing it) and drop all kept flags.
     *
     * @return every flag set since the flags were last reported (`SOURCE_*` / `STATUS_*` bits)
     * @throws IOException on bus error
     */
    @Synchronized
    fun clearFlags(): Int {
        val status = readStatus()
        pending = 0
        return status
    }

    /**
     * Output a square wave on `INTB/CLKOUT`, or switch it to interrupt output.
     *
     * @param frequencyHz 1, 4096, 8192 or 32768 (`INTCN`=0); `null` sets `INTCN`=1
     * @throws IllegalArgumentException for any other frequency (nothing is written)
     * @throws IOException on bus error
     */
    fun setSquareWave(frequencyHz: Int?) {
        if (frequencyHz == null) {
            updateReg(REG_CONFIG1, 0, CFG1_INTCN)
            return
        }
        val rs = when (frequencyHz) {
            1 -> 0x00
            4096 -> 0x02
            8192 -> 0x04
            32768 -> 0x06
            else -> throw IllegalArgumentException("frequencyHz must be 1, 4096, 8192, 32768 or null")
        }
        updateReg(REG_CONFIG1, CFG1_INTCN or CFG1_RS, rs)
    }

    /**
     * Synchronise to a reference on `INTA/CLKIN`, or use the crystal.
     *
     * @param frequencyHz 1, 50, 60 or 32768 (`ECLK`=1, `CLKSEL`, `Clock_sync_reg`=00 for 1 Hz,
     *   01 otherwise); `null` returns to the internal oscillator (`Clock_sync_reg`=10)
     * @throws IllegalArgumentException for any other frequency (nothing is written)
     * @throws IOException on bus error
     */
    fun setExternalClock(frequencyHz: Int?) {
        if (frequencyHz == null) {
            updateReg(REG_CONFIG1, CFG1_ECLK, 0)
            writeReg(REG_CLOCK_SYNC, SYNC_INTERNAL)
            return
        }
        val clksel = when (frequencyHz) {
            1 -> 0x00
            50 -> 0x10
            60 -> 0x20
            32768 -> 0x30
            else -> throw IllegalArgumentException("frequencyHz must be 1, 50, 60, 32768 or null")
        }
        writeReg(REG_CLOCK_SYNC, if (frequencyHz == 1) SYNC_EXT_1HZ else SYNC_EXT_FAST)
        updateReg(REG_CONFIG1, CFG1_CLKSEL, CFG1_ECLK or clksel)
    }

    /**
     * Start the countdown: `TIF` is set after [count] / [frequencyHz] seconds. Resets the timer
     * (`TE`=0), writes `Timer_Init`, then sets `TFS`/`TRPT` and `TE`=1.
     *
     * @param count 1–255
     * @param frequencyHz 1024, 256, 64 or 16
     * @param repeat reload `Timer_Init` at zero and keep counting
     * @throws IllegalArgumentException if an argument is out of range (nothing is written)
     * @throws IOException on bus error
     */
    fun setTimer(count: Int, frequencyHz: Int, repeat: Boolean = false) {
        checkRange("count", count.toLong(), 1, 255)
        val tfs = when (frequencyHz) {
            1024 -> 0x00
            256 -> 0x01
            64 -> 0x02
            16 -> 0x03
            else -> throw IllegalArgumentException("frequencyHz must be 1024, 256, 64 or 16")
        }
        val cfg = tfs or if (repeat) TMR_TRPT else 0
        writeReg(REG_TIMER_CONFIG, cfg)
        writeReg(REG_TIMER_INIT, count)
        writeReg(REG_TIMER_CONFIG, cfg or TMR_TE)
    }

    /**
     * Pause the running countdown (`TPAUSE`=1).
     *
     * @throws IOException on bus error
     */
    fun pauseTimer() = updateReg(REG_TIMER_CONFIG, 0, TMR_TPAUSE)

    /**
     * Resume a paused countdown (`TPAUSE`=0).
     *
     * @throws IOException on bus error
     */
    fun resumeTimer() = updateReg(REG_TIMER_CONFIG, TMR_TPAUSE, 0)

    /**
     * Stop and reset the countdown (`TE`=0, `TPAUSE`=0).
     *
     * @throws IOException on bus error
     */
    fun stopTimer() = updateReg(REG_TIMER_CONFIG, TMR_TE or TMR_TPAUSE, 0)

    /**
     * Read the current countdown value.
     *
     * @return `Timer_Count`, 0–255
     * @throws IOException on bus error
     */
    fun readTimer(): Int = readReg(REG_TIMER_COUNT)

    /**
     * Use `AIN` as a threshold comparator (`D_MODE`=00).
     *
     * @param thresholdV 1.3, 1.7, 2.0 or 2.2 V (`BREF`)
     * @param rising flag on a rising (`true`) or falling crossing (`AIP`)
     * @throws IllegalArgumentException for another threshold (nothing is written)
     * @throws IOException on bus error
     */
    fun setComparator(thresholdV: Double, rising: Boolean = false) {
        val bref = THRESHOLDS.indexOfFirst { abs(thresholdV - it) < 0.05 }
        require(bref >= 0) { "thresholdV must be 1.3, 1.7, 2.0 or 2.2" }
        updateReg(REG_PWR_MGMT, 0x03, 0x00)
        updateReg(REG_CONFIG2, CFG2_BREF, bref shl 4)
        updateReg(REG_INT_POLARITY, POL_AIP, if (rising) POL_AIP else 0)
    }

    /**
     * Use `AIN` as backup supply with power management (`D_MODE`=01); the analog flag then
     * serves as the power-fail flag.
     *
     * @param manualBackup `null` = automatic supply selection; `true` = run from `AIN`,
     *   `false` = run from `VCC` (manual)
     * @throws IOException on bus error
     */
    fun setPowerManagement(manualBackup: Boolean? = null) {
        var value = 0x01
        if (manualBackup != null) value = value or 0x04 or if (manualBackup) 0x08 else 0x00
        writeReg(REG_PWR_MGMT, value)
    }

    /**
     * Configure the trickle charger from `VCC` to `AIN` (power-management mode only). Maximum
     * current = (VCC − Vdiode − VAIN) / R.
     *
     * @param resistorKohm 3, 6 or 11; `null` turns the charger off
     * @param diode add a series diode to the Schottky diode
     * @throws IllegalArgumentException for another resistor value (nothing is written)
     * @throws IOException on bus error
     */
    fun setTrickleCharger(resistorKohm: Int?, diode: Boolean = false) {
        if (resistorKohm == null) {
            writeReg(REG_TRICKLE, 0x00)
            return
        }
        val value = when (resistorKohm) {
            3 -> 0x08
            6 -> 0x0A
            11 -> 0x0B
            else -> throw IllegalArgumentException("resistorKohm must be 3, 6, 11 or null")
        }
        writeReg(REG_TRICKLE, value or if (diode) TRICKLE_DIODE else 0)
    }

    /**
     * Select the `D1` edge that sets `EIF1` (`EIP1`).
     *
     * @param rising `true` = rising edge, `false` = falling edge
     * @throws IOException on bus error
     */
    fun setDigitalInterruptPolarity(rising: Boolean) = updateReg(REG_INT_POLARITY, POL_EIP1, if (rising) POL_EIP1 else 0)

    /**
     * Enable or disable the I²C bus timeout (`I2C_TIMEOUT_EN`).
     *
     * @param enabled `true` keeps the timeout (power-up default)
     * @throws IOException on bus error
     */
    fun setTimeout(enabled: Boolean) = updateReg(REG_CONFIG2, CFG2_I2C_TIMEOUT, if (enabled) CFG2_I2C_TIMEOUT else 0)

    /**
     * Enter the 5 nA data-retention mode (`DATA_RETEN`=1, then `OSCONZ`=1). RAM and registers
     * are kept; the clock stops counting.
     *
     * @throws IOException on bus error
     */
    fun enterDataRetention() {
        updateReg(REG_CONFIG2, 0, CFG2_DATA_RETEN)
        updateReg(REG_CONFIG1, 0, CFG1_OSCONZ)
    }

    /**
     * Leave data-retention mode (`DATA_RETEN`=0, then `OSCONZ`=0).
     *
     * @throws IOException on bus error
     */
    fun exitDataRetention() {
        updateReg(REG_CONFIG2, CFG2_DATA_RETEN, 0)
        updateReg(REG_CONFIG1, CFG1_OSCONZ, 0)
    }

    /**
     * Read RAM bytes in one burst.
     *
     * @param address 0–63
     * @param length 1..64 − address
     * @return the RAM contents
     * @throws IllegalArgumentException if the range leaves the RAM
     * @throws IOException on bus error
     */
    fun readRam(address: Int, length: Int): ByteArray {
        checkRange("address", address.toLong(), 0, (RAM_SIZE - 1).toLong())
        checkRange("length", length.toLong(), 1, (RAM_SIZE - address).toLong())
        return connection.read(REG_RAM + address, length)
    }

    /**
     * Write RAM bytes in one transaction.
     *
     * @param address 0–63
     * @param data 1..64 − address bytes
     * @throws IllegalArgumentException if the range leaves the RAM (nothing is written)
     * @throws IOException on bus error
     */
    fun writeRam(address: Int, data: ByteArray) {
        checkRange("address", address.toLong(), 0, (RAM_SIZE - 1).toLong())
        checkRange("length", data.size.toLong(), 1, (RAM_SIZE - address).toLong())
        connection.write(REG_RAM + address, data)
    }

    /**
     * Read the chip revision.
     *
     * @return `REVID` (`RevID_reg` bits 7:4), 0x1 for the MAX31341B/C
     * @throws IOException on bus error
     */
    fun revision(): Int = readReg(REG_REVID) shr 4

    /**
     * Subscribe to interrupts (falling edge on `INTA` or `INTB`).
     *
     * @param callback called with the `Int_status_reg` flags when any is set
     * @param intPin INT-line pin to arm (default `connection.intPin()`), or `null` for the 5 ms
     *   polling fallback
     * @throws IOException on bus error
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
        }, "max31341-poll").also {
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
            val cb = callback
            if (status != 0 && cb != null) cb(status)
        } catch (e: IOException) {
            // bus error; wait for the next edge/tick rather than propagating
        }
    }

    /**
     * Read (and thereby clear) `Int_status_reg`.
     *
     * @return every flag set since the flags were last reported (`SOURCE_*` / `STATUS_*` bits)
     * @throws IOException on bus error
     */
    fun pollInterrupt(): Int = clearFlags()

    /**
     * Enable interrupt sources (`Int_en_reg`) and set `INTCN`=1.
     *
     * @param source bitwise OR of `SOURCE_*` constants
     * @throws IllegalArgumentException if empty or unknown bits are set (nothing is written)
     * @throws IOException on bus error
     */
    fun enableInterrupt(source: Int) {
        checkSource(source)
        updateReg(REG_INT_EN, 0, source)
        updateReg(REG_CONFIG1, 0, CFG1_INTCN)
    }

    /**
     * Disable interrupt sources (clear their `Int_en_reg` bits).
     *
     * @param source bitwise OR of `SOURCE_*` constants
     * @throws IllegalArgumentException if empty or unknown bits are set (nothing is written)
     * @throws IOException on bus error
     */
    fun disableInterrupt(source: Int) {
        checkSource(source)
        updateReg(REG_INT_EN, source, 0)
    }
}
