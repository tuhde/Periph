package it.uhde.periph.chips.rtc

import groovy.transform.CompileStatic
import groovy.transform.Immutable
import it.uhde.periph.connection.RegisterConnection

/**
 * DS1307 full driver — extends {@link Ds1307Minimal} with clock halt/start, partial time and
 * date access, 12/24-hour mode, the square-wave / static output on {@code SQW/OUT} and the
 * 56-byte battery-backed RAM.
 */
@CompileStatic
class Ds1307Full extends Ds1307Minimal {

    /** Size of the battery-backed SRAM in bytes (registers 0x08–0x3F). */
    public static final int RAM_SIZE = 56

    private static final int CONTROL_OUT  = 0x80
    private static final int CONTROL_SQWE = 0x10
    private static final int CONTROL_RS   = 0x03

    /**
     * Time of day.
     *
     * @param hour   0–23
     * @param minute 0–59
     * @param second 0–59
     */
    @Immutable
    static class Time {
        int hour, minute, second
    }

    /**
     * Calendar date.
     *
     * @param year    absolute year (2000–2099)
     * @param month   1–12
     * @param day     day of month, 1–31
     * @param weekday day of week, 1 (Monday) – 7 (Sunday)
     */
    @Immutable
    static class Date {
        int year, month, day, weekday
    }

    /**
     * Construct the driver. See {@link Ds1307Minimal#Ds1307Minimal(RegisterConnection)}.
     *
     * @param connection configured I²C connection bound to address 0x68 (100 kHz)
     */
    Ds1307Full(RegisterConnection connection) {
        super(connection)
    }

    private int readReg(int reg) {
        return connection.read(reg, 1)[0] & 0xFF
    }

    private void writeReg(int reg, int value) {
        connection.write(reg, [(byte) value] as byte[])
    }

    /**
     * Report whether the oscillator runs.
     *
     * @return {@code true} when {@code SECONDS.CH} = 0
     */
    boolean isRunning() {
        return (readReg(REG_SECONDS) & SECONDS_CH) == 0
    }

    /** Stop the oscillator ({@code CH}=1, keeping the seconds value); minimises the backup current. */
    void halt() {
        writeReg(REG_SECONDS, readReg(REG_SECONDS) | SECONDS_CH)
    }

    /** Start the oscillator ({@code CH}=0, keeping the seconds value). */
    void start() {
        writeReg(REG_SECONDS, readReg(REG_SECONDS) & ~SECONDS_CH & 0xFF)
    }

    /**
     * Report whether the clock holds a valid time. {@code CH}=1 after the first power-up or a
     * lost backup supply; the chip gives no other sign of an earlier power loss.
     *
     * @return {@code true} when {@code CH} = 0
     */
    boolean valid() {
        return isRunning()
    }

    /**
     * Read the time registers (0x00–0x02).
     *
     * @return the time of day ({@code hour} 0–23)
     */
    Time getTime() {
        byte[] raw = connection.read(REG_SECONDS, 3)
        return new Time(hour: decodeHour(raw[2] & 0xFF), minute: bcdToInt(raw[1] & 0x7F), second: bcdToInt(raw[0] & 0x7F))
    }

    /**
     * Read the date registers (0x03–0x06).
     *
     * @return the date ({@code weekday} 1=Monday…7=Sunday)
     */
    Date getDate() {
        byte[] raw = connection.read(REG_DAY, 4)
        return new Date(year: 2000 + bcdToInt(raw[3] & 0xFF), month: bcdToInt(raw[2] & 0x1F),
                day: bcdToInt(raw[1] & 0x3F), weekday: raw[0] & 0x07)
    }

    /**
     * Write {@code SECONDS}, {@code MINUTES} and {@code HOURS} in one transaction, keeping
     * {@code CH} (a halted clock stays halted) and the current 12/24-hour mode.
     *
     * @param hour   0–23
     * @param minute 0–59
     * @param second 0–59
     * @throws IllegalArgumentException if any field is out of range (nothing is written)
     */
    void setTime(int hour, int minute, int second) {
        checkTime(hour, minute, second)
        byte[] cur = connection.read(REG_SECONDS, 3)
        connection.write(REG_SECONDS, [
                (byte) ((cur[0] & SECONDS_CH) | intToBcd(second)),
                (byte) intToBcd(minute),
                (byte) encodeHour(hour, (cur[2] & HOURS_12) != 0)] as byte[])
    }

    /**
     * Write {@code DAY}, {@code DATE}, {@code MONTH} and {@code YEAR} in one transaction.
     *
     * @param year    absolute year (2000–2099)
     * @param month   1–12
     * @param day     day of month, 1–31
     * @param weekday day of week, 1 (Monday) – 7 (Sunday)
     * @throws IllegalArgumentException if any field is out of range (nothing is written)
     */
    void setDate(int year, int month, int day, int weekday) {
        checkDate(year, month, day, weekday)
        connection.write(REG_DAY, [
                (byte) weekday, (byte) intToBcd(day), (byte) intToBcd(month), (byte) intToBcd(year - 2000)] as byte[])
    }

    /**
     * Switch between 12- and 24-hour mode, re-entering the current hour.
     * {@link #getDatetime()} and {@link #getTime()} return 0–23 either way.
     *
     * @param hour12 {@code true} selects 12-hour (AM/PM) mode, {@code false} 24-hour mode
     */
    void setHourMode(boolean hour12) {
        writeReg(REG_HOURS, encodeHour(decodeHour(readReg(REG_HOURS)), hour12))
    }

    /**
     * Enable the square wave on {@code SQW/OUT}, or turn it off.
     *
     * @param frequencyHz 1, 4096, 8192 or 32768; {@code null} clears {@code SQWE} (the pin then
     *                    follows {@code OUT})
     * @throws IllegalArgumentException for any other frequency (nothing is written)
     */
    void setSquareWave(Integer frequencyHz) {
        int rs
        if (frequencyHz == null) {
            rs = -1
        } else {
            switch (frequencyHz.intValue()) {
                case 1: rs = 0x00; break
                case 4096: rs = 0x01; break
                case 8192: rs = 0x02; break
                case 32768: rs = 0x03; break
                default: throw new IllegalArgumentException('frequencyHz must be 1, 4096, 8192, 32768 or null')
            }
        }
        int control = readReg(REG_CONTROL)
        if (rs < 0) {
            writeReg(REG_CONTROL, control & ~CONTROL_SQWE & 0xFF)
        } else {
            writeReg(REG_CONTROL, (control & ~CONTROL_RS & 0xFF) | CONTROL_SQWE | rs)
        }
    }

    /**
     * Drive {@code SQW/OUT} as a static level ({@code SQWE}=0, {@code OUT}=level).
     *
     * @param level {@code true} releases the open-drain pin (high via the pull-up), {@code false}
     *              pulls it low
     */
    void setOutput(boolean level) {
        int control = readReg(REG_CONTROL) & ~(CONTROL_SQWE | CONTROL_OUT) & 0xFF
        writeReg(REG_CONTROL, control | (level ? CONTROL_OUT : 0))
    }

    /**
     * Read the {@code CONTROL} register.
     *
     * @return raw {@code CONTROL} byte ({@code OUT} bit 7, {@code SQWE} bit 4, {@code RS} bits 1:0)
     */
    int getControl() {
        return readReg(REG_CONTROL)
    }

    /**
     * Read battery-backed SRAM (register 0x08 + address).
     *
     * @param address RAM offset 0–55
     * @param length  1…56 − address bytes (no wrap past offset 55)
     * @return the RAM contents
     * @throws IllegalArgumentException if the range is outside the RAM
     */
    byte[] readRam(int address, int length) {
        checkRam(address, length)
        return connection.read(REG_RAM + address, length)
    }

    /**
     * Write battery-backed SRAM in one transaction (register 0x08 + address).
     *
     * @param address RAM offset 0–55
     * @param data    1…56 − address bytes (no wrap past offset 55)
     * @throws IllegalArgumentException if the range is outside the RAM (nothing is written)
     */
    void writeRam(int address, byte[] data) {
        checkRam(address, data.length)
        connection.write(REG_RAM + address, data.clone())
    }

    private static void checkRam(int address, int length) {
        checkRange('address', address, 0, RAM_SIZE - 1)
        if (length < 1 || length > RAM_SIZE - address) {
            throw new IllegalArgumentException('length must be 1..56-address')
        }
    }
}
