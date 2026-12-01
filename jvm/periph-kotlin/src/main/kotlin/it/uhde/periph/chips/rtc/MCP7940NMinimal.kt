package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.RegisterConnection

/**
 * MCP7940N battery-backed I²C real-time clock/calendar with SRAM (Microchip) — minimal interface.
 *
 * A BCD calendar clock (years 2000–2099) with two alarms, a multifunction pin (`MFP`), digital
 * trimming, a `VBAT` backup switch-over with a power-fail time-stamp and 64 bytes of SRAM. Fixed
 * I²C address 0x6F.
 *
 * The constructor only reads `RTCSEC` and `RTCWKDAY` to confirm the chip answers. The oscillator
 * is off after power-up; [setDatetime] starts it (`ST` = 1). Writing `RTCWKDAY` always clears
 * `PWRFAIL` and the power-fail time-stamps.
 *
 * Weekday convention: 0 = Sunday .. 6 = Saturday (stored as weekday + 1).
 *
 * @param connection configured I²C connection bound to address 0x6F
 * @throws java.io.IOException on bus error (the chip did not answer)
 */
open class MCP7940NMinimal(protected val connection: RegisterConnection) {

    /** Calendar value: year 2000–2099, weekday 0 = Sunday .. 6 = Saturday, hour 0–23. */
    data class DateTime(
        val year: Int,
        val month: Int,
        val day: Int,
        val weekday: Int,
        val hour: Int,
        val minute: Int,
        val second: Int,
    )

    companion object {
        /** Fixed 7-bit I²C address. */
        const val DEFAULT_ADDRESS = 0x6F

        const val REG_RTCSEC = 0x00
        const val REG_RTCWKDAY = 0x03
        const val REG_RTCMTH = 0x05
        const val REG_CONTROL = 0x07
        const val REG_OSCTRIM = 0x08
        const val REG_ALM0 = 0x0A
        const val REG_ALM1 = 0x11
        const val REG_PWRDN = 0x18
        const val REG_SRAM = 0x20

        const val ST = 0x80
        const val OSCRUN = 0x20
        const val PWRFAIL = 0x10
        const val VBATEN = 0x08
        const val LPYR = 0x20

        internal fun checkRange(name: String, value: Long, low: Long, high: Long) {
            require(value in low..high) { "$name must be $low-$high" }
        }

        internal fun bcdToInt(b: Int): Int = (b shr 4) * 10 + (b and 0x0F)

        internal fun intToBcd(v: Int): Int = ((v / 10) shl 4) or (v % 10)

        /** Decode an hour register: 12-hour mode (bit 6, bit 5 = PM) is converted to 0–23. */
        internal fun hourFromReg(b: Int): Int =
            if (b and 0x40 != 0) bcdToInt(b and 0x1F) % 12 + (if (b and 0x20 != 0) 12 else 0) else bcdToInt(b and 0x3F)

        internal fun weekdayFromReg(b: Int): Int = ((b and 0x07) + 6) % 7
    }

    init {
        readReg(REG_RTCSEC)
        readReg(REG_RTCWKDAY)
    }

    protected fun readReg(reg: Int): Int = connection.read(reg, 1)[0].toInt() and 0xFF

    protected fun writeReg(reg: Int, value: Int) {
        connection.write(reg, byteArrayOf(value.toByte()))
    }

    protected fun updateReg(reg: Int, clear: Int, set: Int) {
        writeReg(reg, (readReg(reg) and clear.inv()) or set)
    }

    /**
     * Read the clock in one burst (0x00–0x06); a 12-hour setting is converted to 0–23.
     *
     * @return the date and time (weekday 0 = Sunday)
     * @throws java.io.IOException on bus error
     */
    fun getDatetime(): DateTime {
        val b = connection.read(REG_RTCSEC, 7).map { it.toInt() and 0xFF }
        return DateTime(
            2000 + bcdToInt(b[6]), bcdToInt(b[5] and 0x1F), bcdToInt(b[4] and 0x3F), weekdayFromReg(b[3]),
            hourFromReg(b[2]), bcdToInt(b[1] and 0x7F), bcdToInt(b[0] and 0x7F),
        )
    }

    /**
     * Write 0x00–0x06 in one transaction in 24-hour mode and start the oscillator (`ST` = 1).
     * Keeps `VBATEN`; writing `RTCWKDAY` clears `PWRFAIL` and the time-stamps.
     *
     * @param year 2000–2099
     * @param month 1–12
     * @param day 1–31
     * @param weekday 0 = Sunday .. 6 = Saturday
     * @param hour 0–23
     * @param minute 0–59
     * @param second 0–59
     * @throws IllegalArgumentException if a field is out of range (nothing written)
     * @throws java.io.IOException on bus error
     */
    fun setDatetime(year: Int, month: Int, day: Int, weekday: Int, hour: Int, minute: Int, second: Int) {
        checkRange("year", year.toLong(), 2000, 2099)
        checkRange("month", month.toLong(), 1, 12)
        checkRange("day", day.toLong(), 1, 31)
        checkRange("weekday", weekday.toLong(), 0, 6)
        checkRange("hour", hour.toLong(), 0, 23)
        checkRange("minute", minute.toLong(), 0, 59)
        checkRange("second", second.toLong(), 0, 59)
        val vbaten = readReg(REG_RTCWKDAY) and VBATEN
        connection.write(
            REG_RTCSEC,
            byteArrayOf(
                (ST or intToBcd(second)).toByte(), intToBcd(minute).toByte(), intToBcd(hour).toByte(),
                (vbaten or (weekday + 1)).toByte(), intToBcd(day).toByte(), intToBcd(month).toByte(),
                intToBcd(year - 2000).toByte(),
            ),
        )
    }
}
