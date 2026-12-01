package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * PCF8563 — real-time clock/calendar (NXP) — minimal interface.
 *
 * <p>Reads and sets the BCD calendar clock (24-hour, 2000–2099) with no
 * configuration beyond the connection. The constructor reads the two control
 * registers as a bus check (the chip has no identity register) and writes
 * nothing. Fixed I²C address 0x51. The time registers are frozen during an
 * access, so the driver always transfers {@code 0x02}–{@code 0x08} as one
 * burst (it must finish within 1 s). There is no battery switch-over circuit.
 *
 * <p>{@code weekday} is 0=Sunday…6=Saturday; the chip does not derive it from
 * the date — the host sets it.
 */
public class PCF8563Minimal {

    /** Fixed I²C address — the PCF8563 has no address pins. */
    public static final int DEFAULT_ADDRESS = 0x51;

    // Register map.
    protected static final int REG_CONTROL_STATUS_1 = 0x00;
    protected static final int REG_CONTROL_STATUS_2 = 0x01;
    protected static final int REG_VL_SECONDS       = 0x02;
    protected static final int REG_CENTURY_MONTHS   = 0x07;
    protected static final int REG_MINUTE_ALARM     = 0x09;
    protected static final int REG_CLKOUT_CONTROL   = 0x0D;
    protected static final int REG_TIMER_CONTROL    = 0x0E;
    protected static final int REG_TIMER            = 0x0F;

    protected final RegisterConnection connection;

    /**
     * Construct the driver. Confirms the device answers by reading
     * {@code Control_status_1}/{@code _2}; writes nothing.
     *
     * @param connection configured I²C connection bound to address 0x51
     * @throws IOException on bus error
     */
    public PCF8563Minimal(RegisterConnection connection) throws IOException {
        this.connection = connection;
        readBurst(REG_CONTROL_STATUS_1, 2);
    }

    // -------------------------------------------------------------------------
    // Register helpers
    // -------------------------------------------------------------------------

    protected int readReg(int reg) throws IOException {
        return connection.read(reg, 1)[0] & 0xFF;
    }

    protected byte[] readBurst(int reg, int n) throws IOException {
        return connection.read(reg, n);
    }

    protected void writeReg(int reg, int value) throws IOException {
        connection.write(reg, new byte[]{(byte) value});
    }

    protected void writeBurst(int reg, int... values) throws IOException {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) out[i] = (byte) values[i];
        connection.write(reg, out);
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
     * Read the current calendar clock (one 7-byte burst from {@code 0x02}).
     * The century bit is ignored.
     *
     * @return the current date and time
     * @throws IOException on bus error
     */
    public DateTime getDatetime() throws IOException {
        byte[] raw = readBurst(REG_VL_SECONDS, 7);
        int second = bcdToInt(raw[0] & 0x7F);
        int minute = bcdToInt(raw[1] & 0x7F);
        int hour = bcdToInt(raw[2] & 0x3F);
        int day = bcdToInt(raw[3] & 0x3F);
        int weekday = raw[4] & 0x07;
        int month = bcdToInt(raw[5] & 0x1F);
        int year = 2000 + bcdToInt(raw[6] & 0xFF);
        return new DateTime(year, month, day, weekday, hour, minute, second);
    }

    /**
     * Write the calendar clock in one transaction ({@code 0x02}–{@code 0x08}),
     * with {@code VL}=0 (clock integrity guaranteed) and the century bit
     * {@code C}=0.
     *
     * @param year    absolute year (2000–2099)
     * @param month   1–12
     * @param day     day of month, 1–31
     * @param weekday day of week, 0 (Sunday) – 6 (Saturday)
     * @param hour    0–23
     * @param minute  0–59
     * @param second  0–59
     * @throws IllegalArgumentException if {@code year} is outside 2000–2099
     * @throws IOException on bus error
     */
    public void setDatetime(int year, int month, int day, int weekday, int hour, int minute, int second) throws IOException {
        if (year < 2000 || year > 2099) throw new IllegalArgumentException("year must be 2000-2099");
        writeBurst(REG_VL_SECONDS,
                intToBcd(second) & 0x7F,   // VL = 0
                intToBcd(minute) & 0x7F,
                intToBcd(hour) & 0x3F,
                intToBcd(day) & 0x3F,
                weekday & 0x07,
                intToBcd(month) & 0x1F,    // C = 0
                intToBcd(year - 2000));
    }
}
