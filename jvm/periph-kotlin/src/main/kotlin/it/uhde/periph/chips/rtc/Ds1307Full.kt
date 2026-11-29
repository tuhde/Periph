package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.RegisterConnection

/**
 * DS1307 full driver — extends [Ds1307Minimal] with clock halt/start, partial time and date
 * access, 12/24-hour mode, the square-wave / static output on `SQW/OUT` and the 56-byte
 * battery-backed RAM.
 *
 * @param connection configured I²C connection bound to address 0x68 (100 kHz)
 */
class Ds1307Full(connection: RegisterConnection) : Ds1307Minimal(connection) {

    companion object {
        /** Size of the battery-backed SRAM in bytes (registers 0x08–0x3F). */
        const val RAM_SIZE = 56

        private const val CONTROL_OUT = 0x80
        private const val CONTROL_SQWE = 0x10
        private const val CONTROL_RS = 0x03

        private fun checkRam(address: Int, length: Int) {
            checkRange("address", address, 0, RAM_SIZE - 1)
            require(length in 1..(RAM_SIZE - address)) { "length must be 1..56-address" }
        }
    }

    /**
     * Time of day.
     *
     * @property hour 0–23
     * @property minute 0–59
     * @property second 0–59
     */
    data class Time(val hour: Int, val minute: Int, val second: Int)

    /**
     * Calendar date.
     *
     * @property year absolute year (2000–2099)
     * @property month 1–12
     * @property day day of month, 1–31
     * @property weekday day of week, 1 (Monday) – 7 (Sunday)
     */
    data class Date(val year: Int, val month: Int, val day: Int, val weekday: Int)

    private fun readReg(reg: Int): Int = connection.read(reg, 1)[0].toInt() and 0xFF

    private fun writeReg(reg: Int, value: Int) {
        connection.write(reg, byteArrayOf(value.toByte()))
    }

    /** `true` when the oscillator runs (`SECONDS.CH` = 0). */
    fun isRunning(): Boolean = readReg(REG_SECONDS) and SECONDS_CH == 0

    /** Stop the oscillator (`CH`=1, keeping the seconds value); minimises the backup current. */
    fun halt() {
        writeReg(REG_SECONDS, readReg(REG_SECONDS) or SECONDS_CH)
    }

    /** Start the oscillator (`CH`=0, keeping the seconds value). */
    fun start() {
        writeReg(REG_SECONDS, readReg(REG_SECONDS) and SECONDS_CH.inv() and 0xFF)
    }

    /**
     * `true` when the clock holds a valid time (`CH`=0). `CH`=1 after the first power-up or a
     * lost backup supply; the chip gives no other sign of an earlier power loss.
     */
    fun valid(): Boolean = isRunning()

    /** Read the time registers (0x00–0x02); `hour` is 0–23. */
    fun getTime(): Time {
        val raw = connection.read(REG_SECONDS, 3).map { it.toInt() and 0xFF }
        return Time(decodeHour(raw[2]), bcdToInt(raw[1] and 0x7F), bcdToInt(raw[0] and 0x7F))
    }

    /** Read the date registers (0x03–0x06); `weekday` is 1=Monday…7=Sunday. */
    fun getDate(): Date {
        val raw = connection.read(REG_DAY, 4).map { it.toInt() and 0xFF }
        return Date(2000 + bcdToInt(raw[3]), bcdToInt(raw[2] and 0x1F), bcdToInt(raw[1] and 0x3F), raw[0] and 0x07)
    }

    /**
     * Write `SECONDS`, `MINUTES` and `HOURS` in one transaction, keeping `CH` (a halted clock
     * stays halted) and the current 12/24-hour mode.
     *
     * @param hour 0–23
     * @param minute 0–59
     * @param second 0–59
     * @throws IllegalArgumentException if any field is out of range (nothing is written)
     */
    fun setTime(hour: Int, minute: Int, second: Int) {
        checkTime(hour, minute, second)
        val cur = connection.read(REG_SECONDS, 3).map { it.toInt() and 0xFF }
        connection.write(REG_SECONDS, byteArrayOf(
            ((cur[0] and SECONDS_CH) or intToBcd(second)).toByte(),
            intToBcd(minute).toByte(),
            encodeHour(hour, cur[2] and HOURS_12 != 0).toByte(),
        ))
    }

    /**
     * Write `DAY`, `DATE`, `MONTH` and `YEAR` in one transaction.
     *
     * @param year absolute year (2000–2099)
     * @param month 1–12
     * @param day day of month, 1–31
     * @param weekday day of week, 1 (Monday) – 7 (Sunday)
     * @throws IllegalArgumentException if any field is out of range (nothing is written)
     */
    fun setDate(year: Int, month: Int, day: Int, weekday: Int) {
        checkDate(year, month, day, weekday)
        connection.write(REG_DAY, byteArrayOf(
            weekday.toByte(), intToBcd(day).toByte(), intToBcd(month).toByte(), intToBcd(year - 2000).toByte(),
        ))
    }

    /**
     * Switch between 12-hour (`true`) and 24-hour (`false`) mode, re-entering the current hour.
     * [getDatetime] and [getTime] return 0–23 either way.
     */
    fun setHourMode(hour12: Boolean) {
        writeReg(REG_HOURS, encodeHour(decodeHour(readReg(REG_HOURS)), hour12))
    }

    /**
     * Enable the square wave on `SQW/OUT`, or turn it off.
     *
     * @param frequencyHz 1, 4096, 8192 or 32768; `null` clears `SQWE` (the pin then follows `OUT`)
     * @throws IllegalArgumentException for any other frequency (nothing is written)
     */
    fun setSquareWave(frequencyHz: Int?) {
        val rs = when (frequencyHz) {
            null -> -1
            1 -> 0x00
            4096 -> 0x01
            8192 -> 0x02
            32768 -> 0x03
            else -> throw IllegalArgumentException("frequencyHz must be 1, 4096, 8192, 32768 or null")
        }
        val control = readReg(REG_CONTROL)
        if (rs < 0) {
            writeReg(REG_CONTROL, control and CONTROL_SQWE.inv() and 0xFF)
        } else {
            writeReg(REG_CONTROL, (control and CONTROL_RS.inv() and 0xFF) or CONTROL_SQWE or rs)
        }
    }

    /**
     * Drive `SQW/OUT` as a static level (`SQWE`=0, `OUT`=level): `true` releases the open-drain
     * pin (high via the pull-up), `false` pulls it low.
     */
    fun setOutput(level: Boolean) {
        val control = readReg(REG_CONTROL) and (CONTROL_SQWE or CONTROL_OUT).inv() and 0xFF
        writeReg(REG_CONTROL, control or (if (level) CONTROL_OUT else 0))
    }

    /** Raw `CONTROL` byte (`OUT` bit 7, `SQWE` bit 4, `RS` bits 1:0). */
    fun getControl(): Int = readReg(REG_CONTROL)

    /**
     * Read battery-backed SRAM (register 0x08 + address).
     *
     * @param address RAM offset 0–55
     * @param length 1…56 − address bytes (no wrap past offset 55)
     * @throws IllegalArgumentException if the range is outside the RAM
     */
    fun readRam(address: Int, length: Int): ByteArray {
        checkRam(address, length)
        return connection.read(REG_RAM + address, length)
    }

    /**
     * Write battery-backed SRAM in one transaction (register 0x08 + address).
     *
     * @param address RAM offset 0–55
     * @param data 1…56 − address bytes (no wrap past offset 55)
     * @throws IllegalArgumentException if the range is outside the RAM (nothing is written)
     */
    fun writeRam(address: Int, data: ByteArray) {
        checkRam(address, data.size)
        connection.write(REG_RAM + address, data.copyOf())
    }
}
