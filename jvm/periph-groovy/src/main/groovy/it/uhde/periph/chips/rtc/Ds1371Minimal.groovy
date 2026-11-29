package it.uhde.periph.chips.rtc

import groovy.transform.CompileStatic
import groovy.transform.Immutable
import it.uhde.periph.connection.RegisterConnection

/**
 * DS1371 — I²C 32-bit binary counter watchdog clock (Maxim Integrated) — minimal interface.
 *
 * <p>A 32-bit binary seconds counter (no BCD calendar) plus a 24-bit counter that works as a
 * periodic alarm, a watchdog or three bytes of RAM. Fixed I²C address 0x68 (shared with the
 * DS1307, DS3231 and PCF8523 — there is no identity register). The constructor reads
 * {@code STATUS} once to confirm the chip answers and writes nothing; the power-up defaults
 * (oscillator running, 32.768 kHz square wave, counter disabled) are left as found.
 *
 * <p>Epoch convention: the counter is treated as Unix time (seconds since 1970-01-01 00:00:00
 * UTC), valid until 2106-02-07 06:28:15. Calendar conversion is done by the driver (UTC, no
 * leap seconds); {@code weekday} is ISO 8601, 1=Monday…7=Sunday.
 */
@CompileStatic
class Ds1371Minimal {

    /** Fixed I²C address. */
    public static final int DEFAULT_ADDRESS = 0x68

    // Register map.
    protected static final int REG_TOD0    = 0x00
    protected static final int REG_WDALM0  = 0x04
    protected static final int REG_CONTROL = 0x07
    protected static final int REG_STATUS  = 0x08

    protected static final int STAT_OSF = 0x80
    protected static final int STAT_AF  = 0x01

    private static final long SECONDS_MAX = 0xFFFFFFFFL
    private static final int[] DAYS_IN_MONTH = [31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31] as int[]

    protected final RegisterConnection connection

    /**
     * Construct the driver. Confirms the device answers by reading {@code STATUS} (no writes —
     * the DS1371 has no identity register).
     *
     * @param connection configured I²C connection bound to address 0x68
     */
    Ds1371Minimal(RegisterConnection connection) {
        this.connection = connection
        connection.read(REG_STATUS, 1)
    }

    protected static void checkRange(String name, long value, long low, long high) {
        if (value < low || value > high) {
            throw new IllegalArgumentException("${name} must be ${low}-${high}".toString())
        }
    }

    /**
     * UTC calendar value of the counter.
     *
     * @param year    absolute year (1970–2106)
     * @param month   1–12
     * @param day     day of month, 1–31
     * @param weekday day of week, 1 (Monday) – 7 (Sunday)
     * @param hour    0–23
     * @param minute  0–59
     * @param second  0–59
     */
    @Immutable
    static class DateTime {
        int year, month, day, weekday, hour, minute, second
    }

    /**
     * Convert a Unix-time counter value to a UTC calendar date/time.
     *
     * @param seconds 0–4294967295
     * @return the date and time; weekday is ISO 8601
     */
    static DateTime secondsToDatetime(long seconds) {
        long days = seconds.intdiv(86400L) as long
        long rem = seconds % 86400L
        // Civil-from-days (H. Hinnant); all values are non-negative here.
        long z = days + 719468L
        long era = z.intdiv(146097L) as long
        long doe = z - era * 146097L
        long yoe = (doe - doe.intdiv(1460L) + doe.intdiv(36524L) - doe.intdiv(146096L)).intdiv(365L) as long
        long doy = doe - (365L * yoe + yoe.intdiv(4L) - yoe.intdiv(100L))
        long mp = (5L * doy + 2L).intdiv(153L) as long
        int month = (int) (mp < 10L ? mp + 3L : mp - 9L)
        int year = (int) (yoe + era * 400L + (month <= 2 ? 1L : 0L))
        int day = (int) (doy - (153L * mp + 2L).intdiv(5L) + 1L)
        int weekday = (int) ((days + 3L) % 7L + 1L)  // 1970-01-01 was a Thursday
        return new DateTime(year: year, month: month, day: day, weekday: weekday,
                hour: (int) rem.intdiv(3600L), minute: (int) (rem.intdiv(60L) % 60L), second: (int) (rem % 60L))
    }

    /**
     * Convert a UTC calendar date/time to the Unix-time counter value.
     *
     * @param year   1970–2106
     * @param month  1–12
     * @param day    1..days in month
     * @param hour   0–23
     * @param minute 0–59
     * @param second 0–59
     * @return seconds since 1970-01-01 00:00:00 UTC
     * @throws IllegalArgumentException if a field is out of range or the result exceeds 32 bits
     */
    static long datetimeToSeconds(int year, int month, int day, int hour, int minute, int second) {
        checkRange('year', year, 1970, 2106)
        checkRange('month', month, 1, 12)
        boolean leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
        checkRange('day', day, 1, month == 2 && leap ? 29 : DAYS_IN_MONTH[month - 1])
        checkRange('hour', hour, 0, 23)
        checkRange('minute', minute, 0, 59)
        checkRange('second', second, 0, 59)
        long y = year - (month <= 2 ? 1 : 0)
        long era = y.intdiv(400L) as long
        long yoe = y - era * 400L
        long doy = (153L * (month > 2 ? month - 3 : month + 9) + 2L).intdiv(5L) + day - 1
        long doe = yoe * 365L + yoe.intdiv(4L) - yoe.intdiv(100L) + doy
        long days = era * 146097L + doe - 719468L
        long seconds = days * 86400L + hour * 3600L + minute * 60L + second
        if (seconds > SECONDS_MAX) {
            throw new IllegalArgumentException('date/time must not be after 2106-02-07 06:28:15')
        }
        return seconds
    }

    /**
     * Read the 32-bit time-of-day counter in one 4-byte burst. Check
     * {@link Ds1371Full#oscillatorStopped()} to know whether the value is valid.
     *
     * @return seconds since the Unix epoch, 0–4294967295
     */
    long getSeconds() {
        byte[] b = connection.read(REG_TOD0, 4)
        return (b[0] & 0xFFL) | (b[1] & 0xFFL) << 8 | (b[2] & 0xFFL) << 16 | (b[3] & 0xFFL) << 24
    }

    /**
     * Write the 32-bit counter in one transaction and clear {@code OSF}. The write resets the
     * divider chain; the next increment follows one second later.
     *
     * @param seconds 0–4294967295 (Unix time)
     * @throws IllegalArgumentException if seconds is out of range (nothing is written)
     */
    void setSeconds(long seconds) {
        checkRange('seconds', seconds, 0L, SECONDS_MAX)
        connection.write(REG_TOD0, [(byte) seconds, (byte) (seconds >> 8), (byte) (seconds >> 16),
                                    (byte) (seconds >> 24)] as byte[])
        // OSF <- 0; writing AF = 1 leaves AF unchanged.
        connection.write(REG_STATUS, [(byte) STAT_AF] as byte[])
    }

    /**
     * Read the counter and convert it to a UTC calendar date/time ({@code OSF} is not checked).
     *
     * @return the current date and time
     */
    DateTime getDatetime() {
        return secondsToDatetime(getSeconds())
    }

    /**
     * Convert a UTC calendar date/time to seconds and write the counter (clears {@code OSF}).
     * {@code weekday} is range-checked but otherwise ignored.
     *
     * @param year    1970–2106 (up to 2106-02-07 06:28:15)
     * @param month   1–12
     * @param day     1..days in month
     * @param weekday 1–7 (ignored)
     * @param hour    0–23
     * @param minute  0–59
     * @param second  0–59
     * @throws IllegalArgumentException if any field is out of range (nothing is written)
     */
    void setDatetime(int year, int month, int day, int weekday, int hour, int minute, int second) {
        checkRange('weekday', weekday, 1, 7)
        setSeconds(datetimeToSeconds(year, month, day, hour, minute, second))
    }
}
