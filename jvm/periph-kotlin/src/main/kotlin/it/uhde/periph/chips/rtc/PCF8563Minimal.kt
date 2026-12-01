package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.RegisterConnection

/**
 * PCF8563 — real-time clock/calendar (NXP) — minimal interface.
 *
 * Reads and sets the BCD calendar clock (24-hour, 2000–2099) with no
 * configuration beyond the connection. Construction reads the two control
 * registers as a bus check (the chip has no identity register) and writes
 * nothing. Fixed I²C address 0x51. The time registers are frozen during an
 * access, so the driver always transfers `0x02`–`0x08` as one burst (it must
 * finish within 1 s). There is no battery switch-over circuit.
 *
 * `weekday` is 0=Sunday…6=Saturday; the chip does not derive it from the
 * date — the host sets it.
 *
 * @param connection configured I²C connection bound to address 0x51
 */
open class PCF8563Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** Fixed I²C address — the PCF8563 has no address pins. */
        const val DEFAULT_ADDRESS = 0x51

        // Register map.
        const val REG_CONTROL_STATUS_1 = 0x00
        const val REG_CONTROL_STATUS_2 = 0x01
        const val REG_VL_SECONDS = 0x02
        const val REG_CENTURY_MONTHS = 0x07
        const val REG_MINUTE_ALARM = 0x09
        const val REG_CLKOUT_CONTROL = 0x0D
        const val REG_TIMER_CONTROL = 0x0E
        const val REG_TIMER = 0x0F

        internal fun bcdToInt(b: Int): Int = ((b shr 4) and 0x0F) * 10 + (b and 0x0F)
        internal fun intToBcd(v: Int): Int = ((v / 10) shl 4) or (v % 10)
    }

    init {
        readBurst(REG_CONTROL_STATUS_1, 2)   // presence check (no identity register)
    }

    protected fun readReg(reg: Int): Int = connection.read(reg, 1)[0].toInt() and 0xFF

    protected fun readBurst(reg: Int, n: Int): ByteArray = connection.read(reg, n)

    protected fun writeReg(reg: Int, value: Int) {
        connection.write(reg, byteArrayOf(value.toByte()))
    }

    protected fun writeBurst(reg: Int, vararg values: Int) {
        val out = ByteArray(values.size)
        for (i in values.indices) out[i] = values[i].toByte()
        connection.write(reg, out)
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
     * Read the current calendar clock (one 7-byte burst from `0x02`). The
     * century bit is ignored.
     *
     * @return the current date and time
     */
    fun getDatetime(): DateTime {
        val raw = readBurst(REG_VL_SECONDS, 7)
        return DateTime(
            year = 2000 + bcdToInt(raw[6].toInt() and 0xFF),
            month = bcdToInt(raw[5].toInt() and 0x1F),
            day = bcdToInt(raw[3].toInt() and 0x3F),
            weekday = raw[4].toInt() and 0x07,
            hour = bcdToInt(raw[2].toInt() and 0x3F),
            minute = bcdToInt(raw[1].toInt() and 0x7F),
            second = bcdToInt(raw[0].toInt() and 0x7F),
        )
    }

    /**
     * Write the calendar clock in one transaction (`0x02`–`0x08`), with
     * `VL`=0 (clock integrity guaranteed) and the century bit `C`=0.
     *
     * @param year absolute year (2000–2099; otherwise [IllegalArgumentException])
     * @param month 1–12
     * @param day day of month, 1–31
     * @param weekday day of week, 0 (Sunday) – 6 (Saturday)
     * @param hour 0–23
     * @param minute 0–59
     * @param second 0–59
     */
    fun setDatetime(year: Int, month: Int, day: Int, weekday: Int, hour: Int, minute: Int, second: Int) {
        require(year in 2000..2099) { "year must be 2000-2099" }
        writeBurst(
            REG_VL_SECONDS,
            intToBcd(second) and 0x7F,   // VL = 0
            intToBcd(minute) and 0x7F,
            intToBcd(hour) and 0x3F,
            intToBcd(day) and 0x3F,
            weekday and 0x07,
            intToBcd(month) and 0x1F,    // C = 0
            intToBcd(year - 2000),
        )
    }
}
