package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.RegisterConnection

/**
 * BQ32000 — real-time clock with trickle charger and backup switchover (Texas Instruments) —
 * minimal interface.
 *
 * Reads and sets the calendar clock (BCD, 24-hour only) with no configuration beyond the
 * connection. Construction reads the seven clock registers once to confirm the chip answers and
 * writes nothing. Fixed I²C address 0x68 (shared with the DS3231, PCF8523 and others — there is
 * no identity register).
 *
 * `weekday` is 0=Sunday…6=Saturday (the chip stores 1…7). Registers 0x00–0x09 cannot be
 * accessed while the chip runs from `VBACK`; such reads throw the bus error.
 *
 * @param connection configured I²C connection bound to address 0x68
 */
open class BQ32000Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** Fixed I²C address. */
        const val DEFAULT_ADDRESS = 0x68

        // Register map.
        const val REG_SECONDS = 0x00
        const val REG_MINUTES = 0x01
        const val REG_CENT_HOURS = 0x02
        const val REG_CAL_CFG1 = 0x07
        const val REG_TCH2 = 0x08
        const val REG_CFG2 = 0x09

        internal fun bcdToInt(b: Int): Int = ((b shr 4) and 0x0F) * 10 + (b and 0x0F)
        internal fun intToBcd(v: Int): Int = ((v / 10) shl 4) or (v % 10)
    }

    init {
        connection.read(REG_SECONDS, 7)  // presence check (no identity register)
    }

    protected fun readReg(reg: Int): Int = connection.read(reg, 1)[0].toInt() and 0xFF

    protected fun writeReg(reg: Int, value: Int) {
        connection.write(reg, byteArrayOf(value.toByte()))
    }

    protected fun update(reg: Int, clearMask: Int, setBits: Int) {
        writeReg(reg, (readReg(reg) and clearMask.inv() and 0xFF) or setBits)
    }

    /**
     * Calendar clock reading.
     *
     * @property year absolute year (2000–2099)
     * @property month 1–12
     * @property day day of month, 1–31
     * @property weekday day of week, 0 (Sunday) – 6 (Saturday)
     * @property hour 0–23
     * @property minute 0–59
     * @property second 0–59
     */
    data class DateTime(
        val year: Int, val month: Int, val day: Int, val weekday: Int,
        val hour: Int, val minute: Int, val second: Int,
    )

    /**
     * Read the current calendar clock (one 7-byte burst from 0x00). The registers are returned as
     * read (century bit ignored); check [BQ32000Full.oscillatorFailed] to know whether the time
     * is valid.
     *
     * @return the current date and time
     */
    fun getDatetime(): DateTime {
        val raw = connection.read(REG_SECONDS, 7)
        return DateTime(
            year = 2000 + bcdToInt(raw[6].toInt() and 0xFF),
            month = bcdToInt(raw[5].toInt() and 0x1F),
            day = bcdToInt(raw[4].toInt() and 0x3F),
            weekday = ((raw[3].toInt() and 0x07) + 6) % 7,
            hour = bcdToInt(raw[2].toInt() and 0x3F),
            minute = bcdToInt(raw[1].toInt() and 0x7F),
            second = bcdToInt(raw[0].toInt() and 0x7F),
        )
    }

    /**
     * Write the calendar clock in one 7-byte transaction starting at 0x00, with `STOP`=0, `OF`=0
     * (clears the oscillator-fail flag) and `CENT_EN`=`CENT`=0.
     *
     * @param year absolute year (2000–2099; otherwise [IllegalArgumentException])
     * @param month 1–12
     * @param day day of month, 1–31
     * @param weekday day of week, 0 (Sunday) – 6 (Saturday; otherwise [IllegalArgumentException]); stored as 1–7
     * @param hour 0–23
     * @param minute 0–59
     * @param second 0–59
     */
    fun setDatetime(year: Int, month: Int, day: Int, weekday: Int, hour: Int, minute: Int, second: Int) {
        require(year in 2000..2099) { "year must be 2000-2099" }
        require(weekday in 0..6) { "weekday must be 0-6" }
        connection.write(
            REG_SECONDS,
            byteArrayOf(
                (intToBcd(second) and 0x7F).toByte(),
                (intToBcd(minute) and 0x7F).toByte(),
                (intToBcd(hour) and 0x3F).toByte(),
                (weekday + 1).toByte(),
                (intToBcd(day) and 0x3F).toByte(),
                (intToBcd(month) and 0x1F).toByte(),
                intToBcd(year - 2000).toByte(),
            ),
        )
    }
}
