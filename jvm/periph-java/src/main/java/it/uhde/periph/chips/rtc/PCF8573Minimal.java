package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * PCF8573 — clock/calendar with power-fail detector (NXP / Philips) —
 * minimal interface.
 * <p>BCD time counter with minutes, hours, days and months only (no seconds,
 * weekday or year register). Every transfer starts with a mode-pointer byte
 * {@code 0 C2 C1 C0 0 B2 B1 B0}, passed as the register argument; only
 * control {@code 000} (execute address) takes data bytes. The constructor
 * does no bus access. I²C address 0x68–0x6B (A1, A0).
 */
public class PCF8573Minimal {

    /** Default I²C address (A1 = A0 = 0); 0x68–0x6B are selectable. */
    public static final int DEFAULT_ADDRESS = 0x68;

    // Mode pointers: control nibble in bits 6:4, address nibble in bits 2:0.
    protected static final int MP_TIME            = 0x00;
    protected static final int MP_TIME_DAYS       = 0x02;
    protected static final int MP_ALARM           = 0x04;
    protected static final int MP_FLAGS           = 0x10;
    protected static final int MP_RESET_PRESCALER = 0x20;
    protected static final int MP_TIME_ADJUST     = 0x30;
    protected static final int MP_RESET_NODA      = 0x40;
    protected static final int MP_SET_NODA        = 0x50;
    protected static final int MP_RESET_COMP      = 0x60;

    protected final RegisterConnection connection;

    /**
     * Time counter or alarm value (24-hour).
     * @param month  1–12
     * @param day    1–31
     * @param hour   0–23
     * @param minute 0–59
     */
    public record Time(int month, int day, int hour, int minute) {}

    /**
     * Construct the driver. No bus access.
     * @param connection configured I²C connection bound to 0x68–0x6B
     */
    public PCF8573Minimal(RegisterConnection connection) {
        this.connection = connection;
    }

    protected static int bcdToInt(int b) {
        return ((b >> 4) & 0x0F) * 10 + (b & 0x0F);
    }

    protected static int intToBcd(int v) {
        return ((v / 10) << 4) | (v % 10);
    }

    protected static void check(String name, int value, int low, int high) {
        if (value < low || value > high) {
            throw new IllegalArgumentException(name + " must be " + low + "-" + high);
        }
    }

    protected void command(int modePointer) throws IOException {
        connection.write(modePointer, new byte[0]);
    }

    protected Time readTime(int modePointer) throws IOException {
        byte[] b = connection.read(modePointer, 4);  // hours, minutes, days, months
        return new Time(bcdToInt(b[3] & 0x1F), bcdToInt(b[2] & 0x3F),
                bcdToInt(b[0] & 0x3F), bcdToInt(b[1] & 0x7F));
    }

    protected void writeTime(int modePointer, int month, int day, int hour, int minute) throws IOException {
        check("month", month, 1, 12);
        check("day", day, 1, 31);
        check("hour", hour, 0, 23);
        check("minute", minute, 0, 59);
        connection.write(modePointer, new byte[]{
                (byte) intToBcd(hour), (byte) intToBcd(minute), (byte) intToBcd(day), (byte) intToBcd(month)});
    }

    /**
     * Read the time counter (mode pointer {@code 0x00}, one 4-byte read).
     * @return the current time (24-hour)
     * @throws IOException on bus error
     */
    public Time getTime() throws IOException {
        return readTime(MP_TIME);
    }

    /**
     * Write the time counter (execute address {@code 0x00}, also clears
     * {@code POWF}) and reset the prescaler ({@code 0x20}) so the seconds
     * restart at 0.
     * @param month  1–12
     * @param day    1–31
     * @param hour   0–23
     * @param minute 0–59
     * @throws IllegalArgumentException if a value is out of range (nothing is written)
     * @throws IOException on bus error
     */
    public void setTime(int month, int day, int hour, int minute) throws IOException {
        writeTime(MP_TIME, month, day, hour, minute);
        command(MP_RESET_PRESCALER);
    }
}
