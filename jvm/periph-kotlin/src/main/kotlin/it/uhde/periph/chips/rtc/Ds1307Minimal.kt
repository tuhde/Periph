package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.RegisterConnection

/**
 * DS1307 — 64 x 8 serial I²C real-time clock (Maxim Integrated) — minimal interface.
 *
 * BCD calendar clock (seconds…year, 12- or 24-hour mode, leap years up to 2100) for a
 * 32.768 kHz crystal, with 56 bytes of battery-backed SRAM and an open-drain `SQW/OUT` pin. No
 * alarms, no interrupts, no calibration. Fixed I²C address 0x68 (shared with the DS3231, PCF8523
 * and others — there is no identity register), standard mode (100 kHz) only. Construction reads
 * `SECONDS` once to confirm the chip answers and writes nothing.
 *
 * `weekday` is ISO 8601, 1=Monday…7=Sunday (stored as is in `DAY`); `hour` is always 0–23
 * (12-hour register data is converted).
 *
 * @param connection configured I²C connection bound to address 0x68 (100 kHz)
 */
open class Ds1307Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** Fixed I²C address. */
        const val DEFAULT_ADDRESS = 0x68

        // Register map.
        const val REG_SECONDS = 0x00
        const val REG_HOURS = 0x02
        const val REG_DAY = 0x03
        const val REG_CONTROL = 0x07
        const val REG_RAM = 0x08

        const val SECONDS_CH = 0x80
        const val HOURS_12 = 0x40
        const val HOURS_PM = 0x20

        internal fun bcdToInt(b: Int): Int = ((b shr 4) and 0x0F) * 10 + (b and 0x0F)
        internal fun intToBcd(v: Int): Int = ((v / 10) shl 4) or (v % 10)

        internal fun decodeHour(raw: Int): Int =
            if (raw and HOURS_12 != 0) bcdToInt(raw and 0x1F) % 12 + (if (raw and HOURS_PM != 0) 12 else 0)
            else bcdToInt(raw and 0x3F)

        internal fun encodeHour(hour: Int, hour12: Boolean): Int {
            if (!hour12) return intToBcd(hour)
            val h12 = if (hour % 12 == 0) 12 else hour % 12
            return HOURS_12 or (if (hour >= 12) HOURS_PM else 0) or intToBcd(h12)
        }

        internal fun checkRange(name: String, value: Int, low: Int, high: Int) {
            require(value in low..high) { "$name must be $low-$high" }
        }

        internal fun checkTime(hour: Int, minute: Int, second: Int) {
            checkRange("hour", hour, 0, 23)
            checkRange("minute", minute, 0, 59)
            checkRange("second", second, 0, 59)
        }

        internal fun checkDate(year: Int, month: Int, day: Int, weekday: Int) {
            checkRange("year", year, 2000, 2099)
            checkRange("month", month, 1, 12)
            checkRange("day", day, 1, 31)
            checkRange("weekday", weekday, 1, 7)
        }
    }

    init {
        connection.read(REG_SECONDS, 1)  // presence check (no identity register)
    }

    /**
     * Calendar clock reading.
     *
     * @property year absolute year (2000–2099)
     * @property month 1–12
     * @property day day of month, 1–31
     * @property weekday day of week, 1 (Monday) – 7 (Sunday)
     * @property hour 0–23
     * @property minute 0–59
     * @property second 0–59
     */
    data class DateTime(
        val year: Int, val month: Int, val day: Int, val weekday: Int,
        val hour: Int, val minute: Int, val second: Int,
    )

    /**
     * Read the current calendar clock (one 7-byte burst from 0x00). 12-hour data is converted to
     * 0–23; check [Ds1307Full.valid] to know whether the clock runs.
     *
     * @return the current date and time
     */
    fun getDatetime(): DateTime {
        val raw = connection.read(REG_SECONDS, 7).map { it.toInt() and 0xFF }
        return DateTime(
            year = 2000 + bcdToInt(raw[6]),
            month = bcdToInt(raw[5] and 0x1F),
            day = bcdToInt(raw[4] and 0x3F),
            weekday = raw[3] and 0x07,
            hour = decodeHour(raw[2]),
            minute = bcdToInt(raw[1] and 0x7F),
            second = bcdToInt(raw[0] and 0x7F),
        )
    }

    /**
     * Write the calendar clock in one 7-byte transaction starting at 0x00, with `CH`=0 (starts
     * the oscillator) and 24-hour mode.
     *
     * @param year absolute year (2000–2099)
     * @param month 1–12
     * @param day day of month, 1–31
     * @param weekday day of week, 1 (Monday) – 7 (Sunday)
     * @param hour 0–23
     * @param minute 0–59
     * @param second 0–59
     * @throws IllegalArgumentException if any field is out of range (nothing is written)
     */
    fun setDatetime(year: Int, month: Int, day: Int, weekday: Int, hour: Int, minute: Int, second: Int) {
        checkDate(year, month, day, weekday)
        checkTime(hour, minute, second)
        connection.write(REG_SECONDS, byteArrayOf(
            intToBcd(second).toByte(), intToBcd(minute).toByte(), intToBcd(hour).toByte(),
            weekday.toByte(), intToBcd(day).toByte(), intToBcd(month).toByte(), intToBcd(year - 2000).toByte(),
        ))
    }
}
