package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.RegisterConnection

/**
 * PCF8573 — clock/calendar with power-fail detector (NXP / Philips) —
 * minimal interface.
 *
 * BCD time counter with minutes, hours, days and months only (no seconds,
 * weekday or year register). Every transfer starts with a mode-pointer byte
 * `0 C2 C1 C0 0 B2 B1 B0`, passed as the register argument; only control
 * `000` (execute address) takes data bytes. Construction does no bus access.
 * I²C address 0x68–0x6B (A1, A0).
 *
 * @param connection configured I²C connection bound to 0x68–0x6B
 */
open class PCF8573Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** Default I²C address (A1 = A0 = 0); 0x68–0x6B are selectable. */
        const val DEFAULT_ADDRESS = 0x68

        // Mode pointers: control nibble in bits 6:4, address nibble in bits 2:0.
        const val MP_TIME = 0x00
        const val MP_TIME_DAYS = 0x02
        const val MP_ALARM = 0x04
        const val MP_FLAGS = 0x10
        const val MP_RESET_PRESCALER = 0x20
        const val MP_TIME_ADJUST = 0x30
        const val MP_RESET_NODA = 0x40
        const val MP_SET_NODA = 0x50
        const val MP_RESET_COMP = 0x60

        internal fun bcdToInt(b: Int): Int = ((b shr 4) and 0x0F) * 10 + (b and 0x0F)
        internal fun intToBcd(v: Int): Int = ((v / 10) shl 4) or (v % 10)

        internal fun check(name: String, value: Int, low: Int, high: Int) {
            require(value in low..high) { "$name must be $low-$high" }
        }
    }

    /**
     * Time counter or alarm value (24-hour).
     * @property month 1–12
     * @property day 1–31
     * @property hour 0–23
     * @property minute 0–59
     */
    data class Time(val month: Int, val day: Int, val hour: Int, val minute: Int)

    protected fun command(modePointer: Int) {
        connection.write(modePointer, ByteArray(0))
    }

    protected fun readTime(modePointer: Int): Time {
        val b = connection.read(modePointer, 4)  // hours, minutes, days, months
        return Time(
            bcdToInt(b[3].toInt() and 0x1F), bcdToInt(b[2].toInt() and 0x3F),
            bcdToInt(b[0].toInt() and 0x3F), bcdToInt(b[1].toInt() and 0x7F),
        )
    }

    protected fun writeTime(modePointer: Int, month: Int, day: Int, hour: Int, minute: Int) {
        check("month", month, 1, 12)
        check("day", day, 1, 31)
        check("hour", hour, 0, 23)
        check("minute", minute, 0, 59)
        connection.write(
            modePointer,
            byteArrayOf(intToBcd(hour).toByte(), intToBcd(minute).toByte(), intToBcd(day).toByte(), intToBcd(month).toByte()),
        )
    }

    /**
     * Read the time counter (mode pointer `0x00`, one 4-byte read).
     * @return the current time (24-hour)
     */
    fun getTime(): Time = readTime(MP_TIME)

    /**
     * Write the time counter (execute address `0x00`, also clears `POWF`) and
     * reset the prescaler (`0x20`) so the seconds restart at 0.
     * @param month 1–12
     * @param day 1–31
     * @param hour 0–23
     * @param minute 0–59
     * @throws IllegalArgumentException if a value is out of range (nothing is written)
     */
    fun setTime(month: Int, day: Int, hour: Int, minute: Int) {
        writeTime(MP_TIME, month, day, hour, minute)
        command(MP_RESET_PRESCALER)
    }
}
