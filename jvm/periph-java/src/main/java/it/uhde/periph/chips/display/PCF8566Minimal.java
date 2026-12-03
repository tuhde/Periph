package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * PCF8566 — 24 x 4 universal LCD segment driver (NXP), minimal driver.
 *
 * <p>Drives an LCD with up to four backplanes and 24 segments (up to twelve 7-segment digits).
 * The chip is write-only over I2C (0x3E with SA0 = VSS, 0x3F with SA0 = VDD); every
 * transaction is {@code [command byte]… [data byte]…}, where bit 7 of a command byte (C)
 * marks whether another command follows. The driver uses the plain {@link Connection}
 * {@code write} call only.
 *
 * <p>The constructor runs the initialization sequence in one transaction: mode set 0xC8 (1:4
 * multiplex, 1/3 bias, display enabled, normal power, continued) and load data pointer 0
 * followed by 12 zero bytes that clear all 24 columns. Wait at least 1 ms after power-on
 * before constructing it.
 */
public class PCF8566Minimal {

    /** 7-bit I2C address with SA0 = VSS. */
    public static final int I2C_ADDRESS = 0x3E;
    /** 7-bit I2C address with SA0 = VDD. */
    public static final int I2C_ADDRESS_SA0_HIGH = 0x3F;

    /** Display RAM columns (segment outputs S0–S23). */
    public static final int COLUMNS = 24;

    /** 7-segment bytes for digits 0–9 in the default 1:4 wiring (bits a c b DP f e g d). */
    public static final int[] SEVEN_SEG = {0xED, 0x60, 0xA7, 0xE3, 0x6A, 0xCB, 0xCF, 0xE0, 0xEF, 0xEB};
    /** Decimal point bit; OR it into a {@link #SEVEN_SEG} byte. */
    public static final int SEG_DP = 0x10;
    /** Blank digit. */
    public static final int SEG_BLANK = 0x00;

    protected static final int CMD_MODE_SET      = 0x40;
    protected static final int CMD_LOAD_PTR      = 0x00;
    protected static final int CMD_DEVICE_SELECT = 0x60;
    protected static final int CMD_BLINK         = 0x70;
    protected static final int CMD_BANK_SELECT   = 0x78;
    protected static final int CONTINUE          = 0x80;
    protected static final int MODE_LP = 0x10;
    protected static final int MODE_E  = 0x08;
    protected static final int MODE_B  = 0x04;

    /** M1:M0 per number of backplanes (index 1–4). */
    protected static final int[] MODE_CODES = {0, 0x01, 0x02, 0x03, 0x00};
    /** Display RAM columns covered by one data byte per number of backplanes (index 1–4). */
    protected static final int[] COLUMNS_PER_BYTE = {0, 8, 4, 3, 2};

    protected final Connection connection;
    protected int backplanes = 4;

    /**
     * Creates the driver and runs the initialization sequence.
     *
     * @param connection plain I2C connection bound to 0x3E or 0x3F
     * @throws IOException on I2C error
     */
    public PCF8566Minimal(Connection connection) throws IOException {
        this.connection = connection;
        byte[] buf = new byte[2 + 12];
        buf[0] = (byte) (CONTINUE | CMD_MODE_SET | MODE_E | MODE_CODES[4]);
        buf[1] = (byte) CMD_LOAD_PTR;
        connection.write(buf);
    }

    protected void writeCmd(int cmd) throws IOException {
        connection.write(new byte[]{(byte) cmd});
    }

    /**
     * Zeroes the display RAM (all segments off) with enough zero bytes to cover all 24 columns
     * in the current drive mode.
     *
     * @throws IOException on I2C error
     */
    public void clear() throws IOException {
        int cpb = COLUMNS_PER_BYTE[backplanes];
        connection.write(new byte[1 + (COLUMNS + cpb - 1) / cpb]);
    }

    /**
     * Loads the data pointer and writes raw display data bytes. One byte covers 2 columns in
     * 1:4 mode (8 / 4 / 3 in static / 1:2 / 1:3 mode). An empty {@code data} sends nothing.
     *
     * @param address RAM column address, 0–23
     * @param data    display data bytes
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if {@code address} is outside 0–23
     */
    public void writeRaw(int address, byte[] data) throws IOException {
        if (address < 0 || address >= COLUMNS) throw new IllegalArgumentException("address must be 0..23");
        if (data.length == 0) return;
        byte[] buf = new byte[1 + data.length];
        buf[0] = (byte) (CMD_LOAD_PTR | address);
        System.arraycopy(data, 0, buf, 1, data.length);
        connection.write(buf);
    }

    /**
     * Writes one 7-segment byte at RAM column {@code position * 2} (1:4 mode).
     *
     * @param position digit position, 0–11
     * @param segments segment byte (bits a c b DP f e g d); see {@link #SEVEN_SEG} and {@link #SEG_DP}
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if {@code position} is outside 0–11
     */
    public void setDigit7seg(int position, int segments) throws IOException {
        if (position < 0 || position >= COLUMNS / 2) throw new IllegalArgumentException("position must be 0..11");
        writeRaw(position * 2, new byte[]{(byte) segments});
    }
}
