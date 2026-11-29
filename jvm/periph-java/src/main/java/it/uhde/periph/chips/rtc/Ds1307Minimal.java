package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * DS1307 — 64 x 8 serial I²C real-time clock (Maxim Integrated) — minimal interface.
 *
 * <p>BCD calendar clock (seconds…year, 12- or 24-hour mode, leap years up to 2100) for a
 * 32.768 kHz crystal, with 56 bytes of battery-backed SRAM and an open-drain {@code SQW/OUT} pin.
 * No alarms, no interrupts, no calibration. Fixed I²C address 0x68 (shared with the DS3231,
 * PCF8523 and others — there is no identity register), standard mode (100 kHz) only. The
 * constructor reads {@code SECONDS} once to confirm the chip answers and writes nothing.
 *
 * <p>{@code weekday} is ISO 8601, 1=Monday…7=Sunday (stored as is in {@code DAY}); {@code hour}
 * is always 0–23 (12-hour register data is converted).
 */
public class Ds1307Minimal {

    /** Fixed I²C address. */
    public static final int DEFAULT_ADDRESS = 0x68;

    // Register map.
    protected static final int REG_SECONDS = 0x00;
    protected static final int REG_HOURS   = 0x02;
    protected static final int REG_DAY     = 0x03;
    protected static final int REG_CONTROL = 0x07;
    protected static final int REG_RAM     = 0x08;

    protected static final int SECONDS_CH = 0x80;
    protected static final int HOURS_12   = 0x40;
    protected static final int HOURS_PM   = 0x20;

    protected final RegisterConnection connection;

    /**
     * Construct the driver. Confirms the device answers by reading {@code SECONDS} (no writes —
     * the DS1307 has no identity register).
     *
     * @param connection configured I²C connection bound to address 0x68 (100 kHz)
     * @throws IOException on bus error
     */
    public Ds1307Minimal(RegisterConnection connection) throws IOException {
        this.connection = connection;
        connection.read(REG_SECONDS, 1);
    }

    protected static int bcdToInt(int b) {
        return ((b >> 4) & 0x0F) * 10 + (b & 0x0F);
    }

    protected static int intToBcd(int v) {
        return ((v / 10) << 4) | (v % 10);
    }

    protected static int decodeHour(int raw) {
        if ((raw & HOURS_12) != 0) {
            return bcdToInt(raw & 0x1F) % 12 + ((raw & HOURS_PM) != 0 ? 12 : 0);
        }
        return bcdToInt(raw & 0x3F);
    }

    protected static int encodeHour(int hour, boolean hour12) {
        if (!hour12) return intToBcd(hour);
        int h12 = hour % 12 == 0 ? 12 : hour % 12;
        return HOURS_12 | (hour >= 12 ? HOURS_PM : 0) | intToBcd(h12);
    }

    protected static void checkRange(String name, int value, int low, int high) {
        if (value < low || value > high) {
            throw new IllegalArgumentException(name + " must be " + low + "-" + high);
        }
    }

    protected static void checkTime(int hour, int minute, int second) {
        checkRange("hour", hour, 0, 23);
        checkRange("minute", minute, 0, 59);
        checkRange("second", second, 0, 59);
    }

    protected static void checkDate(int year, int month, int day, int weekday) {
        checkRange("year", year, 2000, 2099);
        checkRange("month", month, 1, 12);
        checkRange("day", day, 1, 31);
        checkRange("weekday", weekday, 1, 7);
    }

    /**
     * Calendar clock reading.
     *
     * @param year    absolute year (2000–2099)
     * @param month   1–12
     * @param day     day of month, 1–31
     * @param weekday day of week, 1 (Monday) – 7 (Sunday)
     * @param hour    0–23
     * @param minute  0–59
     * @param second  0–59
     */
    public record DateTime(int year, int month, int day, int weekday, int hour, int minute, int second) {}

    /**
     * Read the current calendar clock (one 7-byte burst from 0x00). 12-hour data is converted to
     * 0–23; check {@link Ds1307Full#valid()} to know whether the clock runs.
     *
     * @return the current date and time
     * @throws IOException on bus error
     */
    public DateTime getDatetime() throws IOException {
        byte[] raw = connection.read(REG_SECONDS, 7);
        return new DateTime(
                2000 + bcdToInt(raw[6] & 0xFF),
                bcdToInt(raw[5] & 0x1F),
                bcdToInt(raw[4] & 0x3F),
                raw[3] & 0x07,
                decodeHour(raw[2] & 0xFF),
                bcdToInt(raw[1] & 0x7F),
                bcdToInt(raw[0] & 0x7F));
    }

    /**
     * Write the calendar clock in one 7-byte transaction starting at 0x00, with {@code CH}=0
     * (starts the oscillator) and 24-hour mode.
     *
     * @param year    absolute year (2000–2099)
     * @param month   1–12
     * @param day     day of month, 1–31
     * @param weekday day of week, 1 (Monday) – 7 (Sunday)
     * @param hour    0–23
     * @param minute  0–59
     * @param second  0–59
     * @throws IllegalArgumentException if any field is out of range (nothing is written)
     * @throws IOException on bus error
     */
    public void setDatetime(int year, int month, int day, int weekday, int hour, int minute, int second) throws IOException {
        checkDate(year, month, day, weekday);
        checkTime(hour, minute, second);
        connection.write(REG_SECONDS, new byte[]{
                (byte) intToBcd(second),
                (byte) intToBcd(minute),
                (byte) intToBcd(hour),
                (byte) weekday,
                (byte) intToBcd(day),
                (byte) intToBcd(month),
                (byte) intToBcd(year - 2000)});
    }
}
