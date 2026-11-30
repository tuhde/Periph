package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * MAX31341 — low-current I²C real-time clock with power management (Maxim / Analog Devices) —
 * minimal interface.
 *
 * A BCD calendar clock (24-hour only, century bit, years 2000–2199). Fixed I²C address 0x69.
 * The chip powers up with its digital block in reset and the oscillator off; the constructor
 * checks `RevID_reg` (upper nibble 0x1), writes `SWRSTN`=1 / `OSCONZ`=0 only if the chip is
 * still in that state (a running clock is never reset) and keeps `Rd_RTC`=1.
 *
 * `weekday` is 1=Monday…7=Sunday (the chip's Day register has no fixed meaning).
 *
 * @param connection configured I²C connection bound to address 0x69
 * @throws IOException on bus error or if `REVID` is not 0x1
 */
open class Max31341Minimal(protected val connection: RegisterConnection) {

    /** Calendar value: [weekday] 1=Monday…7=Sunday, [hour] 0–23, [year] 2000–2199. */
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
        /** Fixed I²C address. */
        const val DEFAULT_ADDRESS = 0x69

        // Register map.
        const val REG_CONFIG1 = 0x00
        const val REG_CONFIG2 = 0x01
        const val REG_INT_POLARITY = 0x02
        const val REG_TIMER_CONFIG = 0x03
        const val REG_INT_EN = 0x04
        const val REG_INT_STATUS = 0x05
        const val REG_SECONDS = 0x06
        const val REG_ALM1_SEC = 0x0D
        const val REG_ALM2_MIN = 0x11
        const val REG_TIMER_COUNT = 0x14
        const val REG_TIMER_INIT = 0x15
        const val REG_RAM = 0x16
        const val REG_PWR_MGMT = 0x56
        const val REG_TRICKLE = 0x57
        const val REG_CLOCK_SYNC = 0x58
        const val REG_REVID = 0x59

        const val CFG1_ECLK = 0x80
        const val CFG1_INTCN = 0x40
        const val CFG1_CLKSEL = 0x30
        const val CFG1_OSCONZ = 0x08
        const val CFG1_RS = 0x06
        const val CFG1_SWRSTN = 0x01

        const val CFG2_DATA_RETEN = 0x40
        const val CFG2_BREF = 0x30
        const val CFG2_I2C_TIMEOUT = 0x08
        const val CFG2_RD_RTC = 0x04
        const val CFG2_SET_RTC = 0x02

        private const val REVID = 0x1
        private const val SET_RTC_MS = 10L

        internal fun checkRange(name: String, value: Long, low: Long, high: Long) {
            require(value in low..high) { "$name must be $low-$high" }
        }

        internal fun bcdToInt(b: Int): Int = (b shr 4) * 10 + (b and 0x0F)

        internal fun intToBcd(v: Int): Int = ((v / 10) shl 4) or (v % 10)
    }

    init {
        val revid = readReg(REG_REVID) shr 4
        if (revid != REVID) throw IOException("MAX31341 REVID: expected 0x1, got 0x${revid.toString(16)}")
        val cfg1 = readReg(REG_CONFIG1)
        if (cfg1 and CFG1_SWRSTN == 0 || cfg1 and CFG1_OSCONZ != 0) {
            writeReg(REG_CONFIG1, (cfg1 or CFG1_SWRSTN) and CFG1_OSCONZ.inv())
        }
        val cfg2 = readReg(REG_CONFIG2)
        if (cfg2 and CFG2_RD_RTC == 0) writeReg(REG_CONFIG2, cfg2 or CFG2_RD_RTC)
    }

    protected fun readReg(reg: Int): Int = connection.read(reg, 1)[0].toInt() and 0xFF

    protected fun writeReg(reg: Int, value: Int) {
        connection.write(reg, byteArrayOf(value.toByte()))
    }

    protected fun updateReg(reg: Int, clear: Int, set: Int) {
        writeReg(reg, (readReg(reg) and clear.inv()) or set)
    }

    /**
     * Wait [ms] milliseconds (overridable in tests).
     *
     * @param ms milliseconds
     */
    protected open fun sleep(ms: Long) {
        Thread.sleep(ms)
    }

    /**
     * Read the running clock in one burst (`0x06`–`0x0C`); the century bit adds 100 years.
     *
     * @return the date and time
     * @throws IOException on bus error
     */
    fun getDatetime(): DateTime {
        val b = connection.read(REG_SECONDS, 7).map { it.toInt() and 0xFF }
        return DateTime(
            2000 + bcdToInt(b[6]) + if (b[5] and 0x80 != 0) 100 else 0,
            bcdToInt(b[5] and 0x1F), bcdToInt(b[4] and 0x3F), b[3] and 0x07,
            bcdToInt(b[2] and 0x3F), bcdToInt(b[1] and 0x7F), bcdToInt(b[0] and 0x7F),
        )
    }

    /**
     * Write the time registers in one transaction and load them into the clock by pulsing
     * `Set_RTC` (1, wait 10 ms, 0). The new time starts counting one second later.
     *
     * @param year 2000–2199
     * @param month 1–12
     * @param day 1–31
     * @param weekday 1=Monday…7=Sunday
     * @param hour 0–23
     * @param minute 0–59
     * @param second 0–59
     * @throws IllegalArgumentException if a field is out of range (nothing is written)
     * @throws IOException on bus error
     */
    fun setDatetime(year: Int, month: Int, day: Int, weekday: Int, hour: Int, minute: Int, second: Int) {
        checkRange("year", year.toLong(), 2000, 2199)
        checkRange("month", month.toLong(), 1, 12)
        checkRange("day", day.toLong(), 1, 31)
        checkRange("weekday", weekday.toLong(), 1, 7)
        checkRange("hour", hour.toLong(), 0, 23)
        checkRange("minute", minute.toLong(), 0, 59)
        checkRange("second", second.toLong(), 0, 59)
        connection.write(
            REG_SECONDS,
            byteArrayOf(
                intToBcd(second).toByte(), intToBcd(minute).toByte(), intToBcd(hour).toByte(), weekday.toByte(),
                intToBcd(day).toByte(), ((if (year >= 2100) 0x80 else 0x00) or intToBcd(month)).toByte(),
                intToBcd(year % 100).toByte(),
            ),
        )
        val cfg2 = readReg(REG_CONFIG2) and CFG2_SET_RTC.inv()
        writeReg(REG_CONFIG2, cfg2 or CFG2_SET_RTC)
        sleep(SET_RTC_MS)
        writeReg(REG_CONFIG2, cfg2)
    }
}
