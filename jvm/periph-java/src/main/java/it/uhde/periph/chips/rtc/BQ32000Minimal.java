package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * BQ32000 — real-time clock with trickle charger and backup switchover (Texas Instruments) —
 * minimal interface.
 *
 * <p>Reads and sets the calendar clock (BCD, 24-hour only) with no configuration beyond the
 * connection. The constructor reads the seven clock registers once to confirm the chip answers
 * and writes nothing. Fixed I²C address 0x68 (shared with the DS3231, PCF8523 and others — there
 * is no identity register).
 *
 * <p>{@code weekday} is 0=Sunday…6=Saturday (the chip stores 1…7). Registers 0x00–0x09 cannot be
 * accessed while the chip runs from {@code VBACK}; such reads throw the bus error.
 */
public class BQ32000Minimal {

    /** Fixed I²C address. */
    public static final int DEFAULT_ADDRESS = 0x68;

    // Register map.
    protected static final int REG_SECONDS    = 0x00;
    protected static final int REG_MINUTES    = 0x01;
    protected static final int REG_CENT_HOURS = 0x02;
    protected static final int REG_CAL_CFG1   = 0x07;
    protected static final int REG_TCH2       = 0x08;
    protected static final int REG_CFG2       = 0x09;

    protected final RegisterConnection connection;

    /**
     * Construct the driver. Confirms the device answers by reading the clock registers (no
     * writes — the BQ32000 has no identity register).
     *
     * @param connection configured I²C connection bound to address 0x68
     * @throws IOException on bus error
     */
    public BQ32000Minimal(RegisterConnection connection) throws IOException {
        this.connection = connection;
        connection.read(REG_SECONDS, 7);
    }

    // -------------------------------------------------------------------------
    // Register helpers
    // -------------------------------------------------------------------------

    protected int readReg(int reg) throws IOException {
        return connection.read(reg, 1)[0] & 0xFF;
    }

    protected void writeReg(int reg, int value) throws IOException {
        connection.write(reg, new byte[]{(byte) value});
    }

    protected void update(int reg, int clearMask, int setBits) throws IOException {
        writeReg(reg, (readReg(reg) & ~clearMask & 0xFF) | setBits);
    }

    protected static int bcdToInt(int b) {
        return ((b >> 4) & 0x0F) * 10 + (b & 0x0F);
    }

    protected static int intToBcd(int v) {
        return ((v / 10) << 4) | (v % 10);
    }

    // -------------------------------------------------------------------------
    // Date/time
    // -------------------------------------------------------------------------

    /**
     * Calendar clock reading.
     *
     * @param year    absolute year (2000–2099)
     * @param month   1–12
     * @param day     day of month, 1–31
     * @param weekday day of week, 0 (Sunday) – 6 (Saturday)
     * @param hour    0–23
     * @param minute  0–59
     * @param second  0–59
     */
    public record DateTime(int year, int month, int day, int weekday, int hour, int minute, int second) {}

    /**
     * Read the current calendar clock (one 7-byte burst from 0x00). The registers are returned as
     * read (century bit ignored); check {@link BQ32000Full#oscillatorFailed()} to know whether
     * the time is valid.
     *
     * @return the current date and time
     * @throws IOException on bus error
     */
    public DateTime getDatetime() throws IOException {
        byte[] raw = connection.read(REG_SECONDS, 7);
        int second = bcdToInt(raw[0] & 0x7F);
        int minute = bcdToInt(raw[1] & 0x7F);
        int hour = bcdToInt(raw[2] & 0x3F);
        int weekday = ((raw[3] & 0x07) + 6) % 7;
        int day = bcdToInt(raw[4] & 0x3F);
        int month = bcdToInt(raw[5] & 0x1F);
        int year = 2000 + bcdToInt(raw[6] & 0xFF);
        return new DateTime(year, month, day, weekday, hour, minute, second);
    }

    /**
     * Write the calendar clock in one 7-byte transaction starting at 0x00, with {@code STOP}=0,
     * {@code OF}=0 (clears the oscillator-fail flag) and {@code CENT_EN}={@code CENT}=0.
     *
     * @param year    absolute year (2000–2099)
     * @param month   1–12
     * @param day     day of month, 1–31
     * @param weekday day of week, 0 (Sunday) – 6 (Saturday); stored as 1–7
     * @param hour    0–23
     * @param minute  0–59
     * @param second  0–59
     * @throws IllegalArgumentException if {@code year} is outside 2000–2099 or {@code weekday}
     *                                  outside 0–6
     * @throws IOException on bus error
     */
    public void setDatetime(int year, int month, int day, int weekday, int hour, int minute, int second) throws IOException {
        if (year < 2000 || year > 2099) throw new IllegalArgumentException("year must be 2000-2099");
        if (weekday < 0 || weekday > 6) throw new IllegalArgumentException("weekday must be 0-6");
        connection.write(REG_SECONDS, new byte[]{
                (byte) (intToBcd(second) & 0x7F),
                (byte) (intToBcd(minute) & 0x7F),
                (byte) (intToBcd(hour) & 0x3F),
                (byte) (weekday + 1),
                (byte) (intToBcd(day) & 0x3F),
                (byte) (intToBcd(month) & 0x1F),
                (byte) intToBcd(year - 2000)});
    }
}
