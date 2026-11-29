package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.RegisterConnection

/**
 * DS1371 — I²C 32-bit binary counter watchdog clock (Maxim Integrated) — minimal interface.
 *
 * A 32-bit binary seconds counter (no BCD calendar) plus a 24-bit counter that works as a
 * periodic alarm, a watchdog or three bytes of RAM. Fixed I²C address 0x68 (shared with the
 * DS1307, DS3231 and PCF8523 — there is no identity register). The constructor reads `STATUS`
 * once to confirm the chip answers and writes nothing; the power-up defaults (oscillator
 * running, 32.768 kHz square wave, counter disabled) are left as found.
 *
 * Epoch convention: the counter is treated as Unix time (seconds since 1970-01-01 00:00:00 UTC),
 * valid until 2106-02-07 06:28:15. Calendar conversion is done by the driver (UTC, no leap
 * seconds); `weekday` is ISO 8601, 1=Monday…7=Sunday.
 *
 * @param connection configured I²C connection bound to address 0x68
 */
open class Ds1371Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** Fixed I²C address. */
        const val DEFAULT_ADDRESS = 0x68

        // Register map.
        const val REG_TOD0 = 0x00
        const val REG_WDALM0 = 0x04
        const val REG_CONTROL = 0x07
        const val REG_STATUS = 0x08

        const val STAT_OSF = 0x80
        const val STAT_AF = 0x01

        private const val SECONDS_MAX = 0xFFFFFFFFL
        private val DAYS_IN_MONTH = intArrayOf(31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)

        internal fun checkRange(name: String, value: Long, low: Long, high: Long) {
            require(value in low..high) { "$name must be $low-$high" }
        }

        /**
         * Convert a Unix-time counter value to a UTC calendar date/time.
         *
         * @param seconds 0–4294967295
         * @return the date and time; weekday is ISO 8601
         */
        fun secondsToDatetime(seconds: Long): DateTime {
            val days = seconds / 86400
            val rem = seconds % 86400
            // Civil-from-days (H. Hinnant); all values are non-negative here.
            val z = days + 719468
            val era = z / 146097
            val doe = z - era * 146097
            val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
            val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
            val mp = (5 * doy + 2) / 153
            val month = (if (mp < 10) mp + 3 else mp - 9).toInt()
            val year = (yoe + era * 400 + if (month <= 2) 1 else 0).toInt()
            return DateTime(
                year, month, (doy - (153 * mp + 2) / 5 + 1).toInt(),
                ((days + 3) % 7 + 1).toInt(),  // 1970-01-01 was a Thursday
                (rem / 3600).toInt(), (rem / 60 % 60).toInt(), (rem % 60).toInt(),
            )
        }

        /**
         * Convert a UTC calendar date/time to the Unix-time counter value.
         *
         * @param year 1970–2106
         * @param month 1–12
         * @param day 1..days in month
         * @param hour 0–23
         * @param minute 0–59
         * @param second 0–59
         * @return seconds since 1970-01-01 00:00:00 UTC
         * @throws IllegalArgumentException if a field is out of range or the result exceeds 32 bits
         */
        fun datetimeToSeconds(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long {
            checkRange("year", year.toLong(), 1970, 2106)
            checkRange("month", month.toLong(), 1, 12)
            val leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
            checkRange("day", day.toLong(), 1, (if (month == 2 && leap) 29 else DAYS_IN_MONTH[month - 1]).toLong())
            checkRange("hour", hour.toLong(), 0, 23)
            checkRange("minute", minute.toLong(), 0, 59)
            checkRange("second", second.toLong(), 0, 59)
            val y = (year - if (month <= 2) 1 else 0).toLong()
            val era = y / 400
            val yoe = y - era * 400
            val doy = (153L * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
            val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
            val days = era * 146097 + doe - 719468
            val seconds = days * 86400 + hour * 3600L + minute * 60L + second
            require(seconds <= SECONDS_MAX) { "date/time must not be after 2106-02-07 06:28:15" }
            return seconds
        }
    }

    init {
        connection.read(REG_STATUS, 1)
    }

    /**
     * UTC calendar value of the counter.
     *
     * @property year absolute year (1970–2106)
     * @property month 1–12
     * @property day day of month, 1–31
     * @property weekday day of week, 1 (Monday) – 7 (Sunday)
     * @property hour 0–23
     * @property minute 0–59
     * @property second 0–59
     */
    data class DateTime(val year: Int, val month: Int, val day: Int, val weekday: Int, val hour: Int, val minute: Int, val second: Int)

    /**
     * Read the 32-bit time-of-day counter in one 4-byte burst. Check
     * [Ds1371Full.oscillatorStopped] to know whether the value is valid.
     *
     * @return seconds since the Unix epoch, 0–4294967295
     */
    fun getSeconds(): Long {
        val b = connection.read(REG_TOD0, 4)
        return (b[0].toLong() and 0xFF) or ((b[1].toLong() and 0xFF) shl 8) or
            ((b[2].toLong() and 0xFF) shl 16) or ((b[3].toLong() and 0xFF) shl 24)
    }

    /**
     * Write the 32-bit counter in one transaction and clear `OSF`. The write resets the divider
     * chain; the next increment follows one second later.
     *
     * @param seconds 0–4294967295 (Unix time)
     * @throws IllegalArgumentException if seconds is out of range (nothing is written)
     */
    fun setSeconds(seconds: Long) {
        checkRange("seconds", seconds, 0, SECONDS_MAX)
        connection.write(REG_TOD0, byteArrayOf(
            seconds.toByte(), (seconds shr 8).toByte(), (seconds shr 16).toByte(), (seconds shr 24).toByte()))
        // OSF <- 0; writing AF = 1 leaves AF unchanged.
        connection.write(REG_STATUS, byteArrayOf(STAT_AF.toByte()))
    }

    /**
     * Read the counter and convert it to a UTC calendar date/time (`OSF` is not checked).
     *
     * @return the current date and time
     */
    fun getDatetime(): DateTime = secondsToDatetime(getSeconds())

    /**
     * Convert a UTC calendar date/time to seconds and write the counter (clears `OSF`).
     * `weekday` is range-checked but otherwise ignored.
     *
     * @param year 1970–2106 (up to 2106-02-07 06:28:15)
     * @param month 1–12
     * @param day 1..days in month
     * @param weekday 1–7 (ignored)
     * @param hour 0–23
     * @param minute 0–59
     * @param second 0–59
     * @throws IllegalArgumentException if any field is out of range (nothing is written)
     */
    fun setDatetime(year: Int, month: Int, day: Int, weekday: Int, hour: Int, minute: Int, second: Int) {
        checkRange("weekday", weekday.toLong(), 1, 7)
        setSeconds(datetimeToSeconds(year, month, day, hour, minute, second))
    }
}
