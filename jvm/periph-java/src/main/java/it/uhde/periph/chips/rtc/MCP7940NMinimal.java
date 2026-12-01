package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * MCP7940N battery-backed I²C real-time clock/calendar with SRAM (Microchip) — minimal interface.
 *
 * <p>A BCD calendar clock (years 2000–2099) with two alarms, a multifunction pin ({@code MFP}),
 * digital trimming, a {@code VBAT} backup switch-over with a power-fail time-stamp and 64 bytes of
 * battery-backed SRAM. Fixed I²C address 0x6F.
 *
 * <p>The constructor only reads {@code RTCSEC} and {@code RTCWKDAY} to confirm the chip answers.
 * The oscillator is off after power-up; {@link #setDatetime} starts it ({@code ST} = 1). Writing
 * {@code RTCWKDAY} always clears {@code PWRFAIL} and the power-fail time-stamps.
 *
 * <p>Weekday convention: 0 = Sunday .. 6 = Saturday (stored as weekday + 1).
 */
public class MCP7940NMinimal {

    /** Fixed 7-bit I²C address. */
    public static final int DEFAULT_ADDRESS = 0x6F;

    protected static final int REG_RTCSEC   = 0x00;
    protected static final int REG_RTCWKDAY = 0x03;
    protected static final int REG_RTCMTH   = 0x05;
    protected static final int REG_CONTROL  = 0x07;
    protected static final int REG_OSCTRIM  = 0x08;
    protected static final int REG_ALM0     = 0x0A;
    protected static final int REG_ALM1     = 0x11;
    protected static final int REG_PWRDN    = 0x18;
    protected static final int REG_SRAM     = 0x20;

    protected static final int ST      = 0x80;
    protected static final int OSCRUN  = 0x20;
    protected static final int PWRFAIL = 0x10;
    protected static final int VBATEN  = 0x08;
    protected static final int LPYR    = 0x20;

    protected final RegisterConnection connection;

    /**
     * Calendar value.
     *
     * @param year    2000–2099
     * @param month   1–12
     * @param day     1–31
     * @param weekday 0 = Sunday .. 6 = Saturday
     * @param hour    0–23
     * @param minute  0–59
     * @param second  0–59
     */
    public record DateTime(int year, int month, int day, int weekday, int hour, int minute, int second) {}

    /**
     * Read {@code RTCSEC} and {@code RTCWKDAY} once; no writes.
     *
     * @param connection configured I²C connection bound to address 0x6F
     * @throws IOException on bus error (the chip did not answer)
     */
    public MCP7940NMinimal(RegisterConnection connection) throws IOException {
        this.connection = connection;
        readReg(REG_RTCSEC);
        readReg(REG_RTCWKDAY);
    }

    protected static void checkRange(String name, long value, long low, long high) {
        if (value < low || value > high) {
            throw new IllegalArgumentException(name + " must be " + low + "-" + high);
        }
    }

    protected static int bcdToInt(int b) {
        return (b >> 4) * 10 + (b & 0x0F);
    }

    protected static int intToBcd(int v) {
        return ((v / 10) << 4) | (v % 10);
    }

    /** Decode an hour register: 12-hour mode (bit 6, bit 5 = PM) is converted to 0–23. */
    protected static int hourFromReg(int b) {
        if ((b & 0x40) != 0) return bcdToInt(b & 0x1F) % 12 + ((b & 0x20) != 0 ? 12 : 0);
        return bcdToInt(b & 0x3F);
    }

    protected static int weekdayFromReg(int b) {
        return ((b & 0x07) + 6) % 7;
    }

    protected int readReg(int reg) throws IOException {
        return connection.read(reg, 1)[0] & 0xFF;
    }

    protected void writeReg(int reg, int value) throws IOException {
        connection.write(reg, new byte[]{(byte) value});
    }

    protected void updateReg(int reg, int clear, int set) throws IOException {
        writeReg(reg, (readReg(reg) & ~clear) | set);
    }

    /**
     * Read the clock in one burst (0x00–0x06); a 12-hour setting is converted to 0–23.
     *
     * @return the date and time (weekday 0 = Sunday)
     * @throws IOException on bus error
     */
    public DateTime getDatetime() throws IOException {
        byte[] b = connection.read(REG_RTCSEC, 7);
        return new DateTime(2000 + bcdToInt(b[6] & 0xFF), bcdToInt(b[5] & 0x1F), bcdToInt(b[4] & 0x3F),
                weekdayFromReg(b[3]), hourFromReg(b[2] & 0xFF), bcdToInt(b[1] & 0x7F), bcdToInt(b[0] & 0x7F));
    }

    /**
     * Write 0x00–0x06 in one transaction in 24-hour mode and start the oscillator ({@code ST} = 1).
     * Keeps {@code VBATEN}; writing {@code RTCWKDAY} clears {@code PWRFAIL} and the time-stamps.
     *
     * @param year    2000–2099
     * @param month   1–12
     * @param day     1–31
     * @param weekday 0 = Sunday .. 6 = Saturday
     * @param hour    0–23
     * @param minute  0–59
     * @param second  0–59
     * @throws IllegalArgumentException if a field is out of range (nothing written)
     * @throws IOException              on bus error
     */
    public void setDatetime(int year, int month, int day, int weekday, int hour, int minute, int second)
            throws IOException {
        checkRange("year", year, 2000, 2099);
        checkRange("month", month, 1, 12);
        checkRange("day", day, 1, 31);
        checkRange("weekday", weekday, 0, 6);
        checkRange("hour", hour, 0, 23);
        checkRange("minute", minute, 0, 59);
        checkRange("second", second, 0, 59);
        int vbaten = readReg(REG_RTCWKDAY) & VBATEN;
        connection.write(REG_RTCSEC, new byte[]{
                (byte) (ST | intToBcd(second)), (byte) intToBcd(minute), (byte) intToBcd(hour),
                (byte) (vbaten | (weekday + 1)), (byte) intToBcd(day), (byte) intToBcd(month),
                (byte) intToBcd(year - 2000)});
    }
}
