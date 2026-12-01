package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException
import kotlin.math.abs
import kotlin.math.floor

/**
 * MCP7940N full interface — extends [MCP7940NMinimal] with the oscillator and battery control,
 * the power-fail time-stamps, both alarms, the `MFP` modes (square wave, general-purpose output),
 * trimming, the external clock input, the SRAM and the interrupt API.
 *
 * Interrupt delivery uses `connection.intPin()` wired to `MFP` (rising edge when `ALMPOL` = 1,
 * falling otherwise), or a 1 s polling thread if none is wired.
 *
 * @param connection configured I²C connection bound to address 0x6F
 * @throws java.io.IOException on bus error
 */
class MCP7940NFull(connection: RegisterConnection) : MCP7940NMinimal(connection) {

    /** Alarm match mode (`ALMxMSK`): which fields are compared. */
    enum class AlarmMatch(val code: Int) {
        /** Seconds. */
        SECONDS(0),

        /** Minutes. */
        MINUTES(1),

        /** Hours. */
        HOURS(2),

        /** Day of week. */
        WEEKDAY(3),

        /** Date. */
        DATE(4),

        /** Seconds, minutes, hours, weekday, date and month. */
        ALL(7),
        ;

        companion object {
            internal fun fromCode(code: Int): AlarmMatch? = entries.firstOrNull { it.code == code }
        }
    }

    /**
     * Alarm settings for [setAlarm]. All fields are written; only those selected by [match] are
     * compared. [activeHigh] sets `ALMPOL`, shared by both alarms.
     */
    data class Alarm(
        val second: Int = 0,
        val minute: Int = 0,
        val hour: Int = 0,
        val weekday: Int = 0,
        val date: Int = 1,
        val month: Int = 1,
        val match: AlarmMatch = AlarmMatch.ALL,
        val activeHigh: Boolean = false,
    )

    /** Decoded alarm registers from [getAlarm]; [match] is null for a reserved mask code. */
    data class AlarmStatus(
        val second: Int,
        val minute: Int,
        val hour: Int,
        val weekday: Int,
        val date: Int,
        val month: Int,
        val match: AlarmMatch?,
        val activeHigh: Boolean,
        val flag: Boolean,
        val enabled: Boolean,
    )

    /** One power-fail time-stamp (minute resolution). */
    data class PowerFailTime(val month: Int, val day: Int, val hour: Int, val minute: Int)

    /** The power-down and power-up time-stamps. */
    data class PowerFailTimes(val powerDown: PowerFailTime, val powerUp: PowerFailTime)

    companion object {
        /** Interrupt source: alarm 0 match (`ALM0IF`). */
        const val SOURCE_ALARM0 = 0x01

        /** Interrupt source: alarm 1 match (`ALM1IF`). */
        const val SOURCE_ALARM1 = 0x02

        /** Size of the battery-backed SRAM in bytes. */
        const val SRAM_SIZE = 64

        /** Fine trim step in ppm (2 clocks per minute of 32768 Hz). */
        const val TRIM_FINE_PPM = 2.0 / (60 * 32768) * 1e6

        /** Coarse trim step in ppm (2 clocks 128 times per second of 32768 Hz). */
        const val TRIM_COARSE_PPM = 2.0 * 128 / 32768 * 1e6

        private const val CTRL_OUT = 0x80
        private const val CTRL_SQWEN = 0x40
        private const val CTRL_ALM1EN = 0x20
        private const val CTRL_ALM0EN = 0x10
        private const val CTRL_EXTOSC = 0x08
        private const val CTRL_CRSTRIM = 0x04
        private const val CTRL_SQWFS = 0x03
        private const val ALMPOL = 0x80
        private const val ALMMSK = 0x70
        private const val ALMIF = 0x08
        private const val TRIM_SIGN = 0x80

        private fun checkIndex(index: Int) = require(index == 0 || index == 1) { "index must be 0 or 1" }

        private fun alarmBase(index: Int) = if (index == 0) REG_ALM0 else REG_ALM1

        private fun alarmEnable(index: Int) = if (index == 0) CTRL_ALM0EN else CTRL_ALM1EN

        private fun enableBits(source: Int): Int {
            require(source != 0 && source and (SOURCE_ALARM0 or SOURCE_ALARM1).inv() == 0) {
                "source must be a combination of SOURCE_ALARM0 / SOURCE_ALARM1"
            }
            return (if (source and SOURCE_ALARM0 != 0) CTRL_ALM0EN else 0) or
                (if (source and SOURCE_ALARM1 != 0) CTRL_ALM1EN else 0)
        }
    }

    @Volatile private var callback: ((Int) -> Unit)? = null
    private var intPin: InputPin? = null
    @Volatile private var polling: Boolean = false
    private var pollThread: Thread? = null
    private val edgeHandler = EdgeHandler { handleEdge() }

    /**
     * Report `OSCRUN`.
     *
     * @return true if the oscillator is enabled and running
     */
    fun oscillatorRunning(): Boolean = readReg(REG_RTCWKDAY) and OSCRUN != 0

    /** Start the oscillator (`ST` = 1); the seconds are kept. */
    fun startOscillator() = updateReg(REG_RTCSEC, 0, ST)

    /** Stop the oscillator (`ST` = 0); the clock stops counting. */
    fun stopOscillator() = updateReg(REG_RTCSEC, ST, 0)

    /**
     * Enable or disable the `VBAT` backup input (`VBATEN`); keeps `WKDAY`, clears `PWRFAIL`.
     *
     * @param on true to switch to VBAT when VCC fails
     */
    fun enableBattery(on: Boolean) = updateReg(REG_RTCWKDAY, VBATEN or PWRFAIL, if (on) VBATEN else 0)

    /**
     * Report `PWRFAIL`.
     *
     * @return true if primary power was lost and the time-stamps were logged
     */
    fun powerFailed(): Boolean = readReg(REG_RTCWKDAY) and PWRFAIL != 0

    /**
     * Read the power-down and power-up time-stamps (0x18–0x1F); all zero when `PWRFAIL` is clear.
     *
     * @return both time-stamps
     */
    fun readPowerFailTimes(): PowerFailTimes {
        val b = connection.read(REG_PWRDN, 8).map { it.toInt() and 0xFF }
        fun stamp(o: Int) = PowerFailTime(
            bcdToInt(b[o + 3] and 0x1F), bcdToInt(b[o + 2] and 0x3F), hourFromReg(b[o + 1]), bcdToInt(b[o] and 0x7F),
        )
        return PowerFailTimes(stamp(0), stamp(4))
    }

    /** Clear `PWRFAIL`, which also resets the time-stamps to 0. */
    fun clearPowerFail() = updateReg(REG_RTCWKDAY, PWRFAIL, 0)

    /**
     * Report `LPYR`.
     *
     * @return true if the current year is a leap year
     */
    fun isLeapYear(): Boolean = readReg(REG_RTCMTH) and LPYR != 0

    /**
     * Program an alarm, clear its flag and enable it (`ALMxEN` = 1, `SQWEN` = 0).
     *
     * @param index 0 or 1
     * @param alarm settings
     * @throws IllegalArgumentException on a bad index or field (nothing written)
     */
    fun setAlarm(index: Int, alarm: Alarm) {
        checkIndex(index)
        checkRange("second", alarm.second.toLong(), 0, 59)
        checkRange("minute", alarm.minute.toLong(), 0, 59)
        checkRange("hour", alarm.hour.toLong(), 0, 23)
        checkRange("weekday", alarm.weekday.toLong(), 0, 6)
        checkRange("date", alarm.date.toLong(), 1, 31)
        checkRange("month", alarm.month.toLong(), 1, 12)
        val pol = if (alarm.activeHigh) ALMPOL else 0
        var wkday = (alarm.match.code shl 4) or (alarm.weekday + 1)
        if (index == 0) wkday = wkday or pol else updateReg(REG_ALM0 + 3, ALMPOL, pol)
        connection.write(
            alarmBase(index),
            byteArrayOf(
                intToBcd(alarm.second).toByte(), intToBcd(alarm.minute).toByte(), intToBcd(alarm.hour).toByte(),
                wkday.toByte(), intToBcd(alarm.date).toByte(), intToBcd(alarm.month).toByte(),
            ),
        )
        updateReg(REG_CONTROL, CTRL_SQWEN, alarmEnable(index))
    }

    /**
     * Decode an alarm, its flag and its enable bit.
     *
     * @param index 0 or 1
     * @return the alarm status
     * @throws IllegalArgumentException on a bad index
     */
    fun getAlarm(index: Int): AlarmStatus {
        checkIndex(index)
        val b = connection.read(alarmBase(index), 6).map { it.toInt() and 0xFF }
        val ctrl = readReg(REG_CONTROL)
        return AlarmStatus(
            bcdToInt(b[0] and 0x7F), bcdToInt(b[1] and 0x7F), hourFromReg(b[2]), weekdayFromReg(b[3]),
            bcdToInt(b[4] and 0x3F), bcdToInt(b[5] and 0x1F), AlarmMatch.fromCode((b[3] and ALMMSK) shr 4),
            b[3] and ALMPOL != 0, b[3] and ALMIF != 0, ctrl and alarmEnable(index) != 0,
        )
    }

    /**
     * Disable an alarm (`ALMxEN` = 0).
     *
     * @param index 0 or 1
     */
    fun disableAlarm(index: Int) {
        checkIndex(index)
        updateReg(REG_CONTROL, alarmEnable(index), 0)
    }

    /**
     * Report an alarm flag `ALMxIF` (not cleared).
     *
     * @param index 0 or 1
     * @return true if the alarm matched since the flag was cleared
     */
    fun alarmFlag(index: Int): Boolean {
        checkIndex(index)
        return readReg(alarmBase(index) + 3) and ALMIF != 0
    }

    /**
     * Clear an alarm flag (`ALMxIF` = 0, other bits kept); it sets again while the match persists.
     *
     * @param index 0 or 1
     */
    fun clearAlarmFlag(index: Int) {
        checkIndex(index)
        updateReg(alarmBase(index) + 3, ALMIF, 0)
    }

    /**
     * Output a square wave on `MFP`, or switch it off. Enabling clears both alarm enables; 64 Hz
     * is the coarse-trim output (`CRSTRIM` = 1), the other rates clear `CRSTRIM`.
     *
     * @param frequencyHz 1, 4096, 8192, 32768 or 64; null sets `SQWEN` = 0
     * @throws IllegalArgumentException for another rate
     */
    fun setSquareWave(frequencyHz: Int?) {
        if (frequencyHz == null) {
            updateReg(REG_CONTROL, CTRL_SQWEN, 0)
            return
        }
        val bits = when (frequencyHz) {
            1 -> CTRL_SQWEN
            4096 -> CTRL_SQWEN or 0x01
            8192 -> CTRL_SQWEN or 0x02
            32768 -> CTRL_SQWEN or 0x03
            64 -> CTRL_SQWEN or CTRL_CRSTRIM
            else -> throw IllegalArgumentException("frequencyHz must be 1, 4096, 8192, 32768, 64 or null")
        }
        updateReg(REG_CONTROL, CTRL_SQWEN or CTRL_ALM0EN or CTRL_ALM1EN or CTRL_CRSTRIM or CTRL_SQWFS, bits)
    }

    /**
     * Set the `MFP` general-purpose output level (`OUT`); only effective with the square wave and
     * both alarms disabled.
     *
     * @param level true = high
     */
    fun setOutput(level: Boolean) = updateReg(REG_CONTROL, CTRL_OUT, if (level) CTRL_OUT else 0)

    /**
     * Set digital trimming to the nearest achievable correction (positive = add clocks, `SIGN` = 1;
     * 0 disables trimming).
     *
     * @param ppm up to 127 steps of [TRIM_FINE_PPM] (≈ 129 ppm) or [TRIM_COARSE_PPM]
     * @param coarse coarse mode (`CRSTRIM` = 1)
     * @throws IllegalArgumentException if ppm needs more than 127 steps (nothing written)
     */
    fun setTrim(ppm: Double, coarse: Boolean = false) {
        val step = if (coarse) TRIM_COARSE_PPM else TRIM_FINE_PPM
        val n = floor(abs(ppm) / step + 0.5)
        require(n <= 127) { "ppm out of range (max %.1f)".format(127 * step) }
        writeReg(REG_OSCTRIM, (if (ppm > 0) TRIM_SIGN else 0) or n.toInt())
        updateReg(REG_CONTROL, CTRL_CRSTRIM, if (coarse) CTRL_CRSTRIM else 0)
    }

    /**
     * Read the trim correction using the `CRSTRIM` mode.
     *
     * @return ppm (positive = clocks added)
     */
    fun getTrim(): Double {
        val t = readReg(REG_OSCTRIM)
        val step = if (readReg(REG_CONTROL) and CTRL_CRSTRIM != 0) TRIM_COARSE_PPM else TRIM_FINE_PPM
        return (if (t and TRIM_SIGN != 0) 1 else -1) * (t and 0x7F) * step
    }

    /**
     * Select an external 32.768 kHz clock on `X1` (`EXTOSC`).
     *
     * @param on true = external clock, false = crystal
     */
    fun useExternalClock(on: Boolean) = updateReg(REG_CONTROL, CTRL_EXTOSC, if (on) CTRL_EXTOSC else 0)

    /**
     * Read SRAM bytes in one burst.
     *
     * @param address 0–63
     * @param length 1..64 − address
     * @return the SRAM contents
     * @throws IllegalArgumentException if the range leaves the SRAM
     */
    fun readSram(address: Int, length: Int): ByteArray {
        checkRange("address", address.toLong(), 0, (SRAM_SIZE - 1).toLong())
        checkRange("length", length.toLong(), 1, (SRAM_SIZE - address).toLong())
        return connection.read(REG_SRAM + address, length)
    }

    /**
     * Write SRAM bytes in one transaction.
     *
     * @param address 0–63
     * @param data 1..64 − address bytes
     * @throws IllegalArgumentException if the range leaves the SRAM
     */
    fun writeSram(address: Int, data: ByteArray) {
        checkRange("address", address.toLong(), 0, (SRAM_SIZE - 1).toLong())
        checkRange("length", data.size.toLong(), 1, (SRAM_SIZE - address).toLong())
        connection.write(REG_SRAM + address, data)
    }

    /**
     * Subscribe to alarm interrupts on [intPin] (rising edge when `ALMPOL` = 1, falling otherwise),
     * or a 1 s polling thread when it is null.
     *
     * @param callback called with the `SOURCE_*` bitmask of the alarms that fired (flags cleared)
     * @param intPin pin wired to `MFP`; defaults to `connection.intPin()`
     */
    fun onInterrupt(callback: (Int) -> Unit, intPin: InputPin? = connection.intPin()) {
        offInterrupt()
        this.callback = callback
        if (intPin != null) {
            val rising = readReg(REG_ALM0 + 3) and ALMPOL != 0
            this.intPin = intPin
            intPin.onEdge(edgeHandler, if (rising) EdgeTrigger.RISING else EdgeTrigger.FALLING)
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
        }, "mcp7940n-poll").also {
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
            val flags = pollInterrupt()
            val cb = callback
            if (flags != 0 && cb != null) cb(flags)
        } catch (e: IOException) {
            // bus error; wait for the next edge/tick rather than propagating
        }
    }

    /**
     * Read both alarm flags and clear the ones that are set.
     *
     * @return [SOURCE_ALARM0] | [SOURCE_ALARM1] bitmask of the set flags
     */
    @Synchronized
    fun pollInterrupt(): Int {
        var flags = 0
        listOf(REG_ALM0 + 3, REG_ALM1 + 3).forEachIndexed { i, reg ->
            val v = readReg(reg)
            if (v and ALMIF != 0) {
                flags = flags or (1 shl i)
                writeReg(reg, v and ALMIF.inv())
            }
        }
        return flags
    }

    /**
     * Enable alarm interrupts on `MFP` (`ALMxEN` = 1, `SQWEN` = 0).
     *
     * @param source bitwise OR of [SOURCE_ALARM0] / [SOURCE_ALARM1]
     * @throws IllegalArgumentException if source is empty or has unknown bits
     */
    fun enableInterrupt(source: Int) = updateReg(REG_CONTROL, CTRL_SQWEN, enableBits(source))

    /**
     * Disable alarm interrupts (`ALMxEN` = 0, `SQWEN` = 0).
     *
     * @param source bitwise OR of [SOURCE_ALARM0] / [SOURCE_ALARM1]
     * @throws IllegalArgumentException if source is empty or has unknown bits
     */
    fun disableInterrupt(source: Int) = updateReg(REG_CONTROL, CTRL_SQWEN or enableBits(source), 0)
}
