package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * MAX31341 — low-current I²C real-time clock with power management (Maxim / Analog Devices) —
 * minimal interface.
 *
 * <p>A BCD calendar clock (24-hour only, century bit, years 2000–2199). Fixed I²C address 0x69.
 * The chip powers up with its digital block in reset and the oscillator off; the constructor
 * checks {@code RevID_reg} (upper nibble 0x1), writes {@code SWRSTN}=1 / {@code OSCONZ}=0 only
 * if the chip is still in that state (a running clock is never reset) and keeps
 * {@code Rd_RTC}=1.
 *
 * <p>{@code weekday} is 1=Monday…7=Sunday (the chip's Day register has no fixed meaning).
 */
public class Max31341Minimal {

    /** Fixed I²C address. */
    public static final int DEFAULT_ADDRESS = 0x69;

    // Register map.
    protected static final int REG_CONFIG1      = 0x00;
    protected static final int REG_CONFIG2      = 0x01;
    protected static final int REG_INT_POLARITY = 0x02;
    protected static final int REG_TIMER_CONFIG = 0x03;
    protected static final int REG_INT_EN       = 0x04;
    protected static final int REG_INT_STATUS   = 0x05;
    protected static final int REG_SECONDS      = 0x06;
    protected static final int REG_ALM1_SEC     = 0x0D;
    protected static final int REG_ALM2_MIN     = 0x11;
    protected static final int REG_TIMER_COUNT  = 0x14;
    protected static final int REG_TIMER_INIT   = 0x15;
    protected static final int REG_RAM          = 0x16;
    protected static final int REG_PWR_MGMT     = 0x56;
    protected static final int REG_TRICKLE      = 0x57;
    protected static final int REG_CLOCK_SYNC   = 0x58;
    protected static final int REG_REVID        = 0x59;

    protected static final int CFG1_ECLK   = 0x80;
    protected static final int CFG1_INTCN  = 0x40;
    protected static final int CFG1_CLKSEL = 0x30;
    protected static final int CFG1_OSCONZ = 0x08;
    protected static final int CFG1_RS     = 0x06;
    protected static final int CFG1_SWRSTN = 0x01;

    protected static final int CFG2_DATA_RETEN  = 0x40;
    protected static final int CFG2_BREF        = 0x30;
    protected static final int CFG2_I2C_TIMEOUT = 0x08;
    protected static final int CFG2_RD_RTC      = 0x04;
    protected static final int CFG2_SET_RTC     = 0x02;

    private static final int REVID = 0x1;
    private static final long SET_RTC_MS = 10;

    protected final RegisterConnection connection;

    /** Calendar value: {@code weekday} 1=Monday…7=Sunday, {@code hour} 0–23, {@code year} 2000–2199. */
    public record DateTime(int year, int month, int day, int weekday, int hour, int minute, int second) {}

    /**
     * Construct the driver: check the revision and start the chip if it is still in its
     * power-up state.
     *
     * @param connection configured I²C connection bound to address 0x69
     * @throws IOException on bus error or if {@code REVID} is not 0x1
     */
    public Max31341Minimal(RegisterConnection connection) throws IOException {
        this.connection = connection;
        int revid = readReg(REG_REVID) >> 4;
        if (revid != REVID) {
            throw new IOException("MAX31341 REVID: expected 0x1, got 0x" + Integer.toHexString(revid));
        }
        int cfg1 = readReg(REG_CONFIG1);
        if ((cfg1 & CFG1_SWRSTN) == 0 || (cfg1 & CFG1_OSCONZ) != 0) {
            writeReg(REG_CONFIG1, (cfg1 | CFG1_SWRSTN) & ~CFG1_OSCONZ);
        }
        int cfg2 = readReg(REG_CONFIG2);
        if ((cfg2 & CFG2_RD_RTC) == 0) writeReg(REG_CONFIG2, cfg2 | CFG2_RD_RTC);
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
     * Wait {@code ms} milliseconds (overridable in tests).
     *
     * @param ms milliseconds
     * @throws IOException when interrupted
     */
    protected void sleep(long ms) throws IOException {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }

    /**
     * Read the running clock in one burst ({@code 0x06}–{@code 0x0C}); the century bit adds 100 years.
     *
     * @return the date and time
     * @throws IOException on bus error
     */
    public DateTime getDatetime() throws IOException {
        byte[] b = connection.read(REG_SECONDS, 7);
        int month = b[5] & 0xFF;
        return new DateTime(2000 + bcdToInt(b[6] & 0xFF) + ((month & 0x80) != 0 ? 100 : 0),
                bcdToInt(month & 0x1F), bcdToInt(b[4] & 0x3F), b[3] & 0x07,
                bcdToInt(b[2] & 0x3F), bcdToInt(b[1] & 0x7F), bcdToInt(b[0] & 0x7F));
    }

    /**
     * Write the time registers in one transaction and load them into the clock by pulsing
     * {@code Set_RTC} (1, wait 10 ms, 0). The new time starts counting one second later.
     *
     * @param year    2000–2199
     * @param month   1–12
     * @param day     1–31
     * @param weekday 1=Monday…7=Sunday
     * @param hour    0–23
     * @param minute  0–59
     * @param second  0–59
     * @throws IllegalArgumentException if a field is out of range (nothing is written)
     * @throws IOException on bus error
     */
    public void setDatetime(int year, int month, int day, int weekday, int hour, int minute, int second)
            throws IOException {
        checkRange("year", year, 2000, 2199);
        checkRange("month", month, 1, 12);
        checkRange("day", day, 1, 31);
        checkRange("weekday", weekday, 1, 7);
        checkRange("hour", hour, 0, 23);
        checkRange("minute", minute, 0, 59);
        checkRange("second", second, 0, 59);
        connection.write(REG_SECONDS, new byte[]{
                (byte) intToBcd(second), (byte) intToBcd(minute), (byte) intToBcd(hour), (byte) weekday,
                (byte) intToBcd(day), (byte) ((year >= 2100 ? 0x80 : 0x00) | intToBcd(month)),
                (byte) intToBcd(year % 100)});
        int cfg2 = readReg(REG_CONFIG2) & ~CFG2_SET_RTC;
        writeReg(REG_CONFIG2, cfg2 | CFG2_SET_RTC);
        sleep(SET_RTC_MS);
        writeReg(REG_CONFIG2, cfg2);
    }
}
