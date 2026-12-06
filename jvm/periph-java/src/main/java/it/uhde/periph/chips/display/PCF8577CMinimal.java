package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * PCF8577C — 32/64-segment LCD direct/duplex driver (NXP), minimal driver.
 *
 * <p>Drives a 32-segment direct-drive LCD. The chip is write-only over I2C (fixed address
 * 0x3A); every transaction is {@code [control byte] [segment byte]…}, where the control byte is
 * {@code MODE BANK V5..V0} (direct/duplex, displayed bank, segment byte vector). The driver
 * uses the plain {@link Connection} {@code write} call only.
 *
 * <p>The constructor blanks the display in one transaction: control byte 0x00 (direct drive,
 * bank A, subaddress 0) followed by four zero bytes. Wait at least 1 ms after power-on before
 * constructing it.
 */
public class PCF8577CMinimal {

    /** Fixed 7-bit I2C address. */
    public static final int I2C_ADDRESS = 0x3A;
    /** Number of segments of one device. */
    public static final int SEGMENTS = 32;

    protected static final int MODE_BIT = 0x80;

    protected final Connection connection;
    /** 0x80 for duplex, 0 for direct drive. */
    protected int mode = 0;
    /** Displayed bank (direct drive), 0 or 1. */
    protected int bank = 0;
    /** Cascade subaddress (control byte V5:V3). */
    protected int sub = 0;
    /** Shadow of the even (bank A / BP1) and odd (bank B / BP2) registers. */
    protected final int[] masks = new int[2];

    /**
     * Creates the driver and blanks the display.
     *
     * @param connection plain I2C connection bound to 0x3A
     * @throws IOException on I2C error
     */
    public PCF8577CMinimal(Connection connection) throws IOException {
        this.connection = connection;
        writeDirect(0, 0);
    }

    protected int control(int register) {
        return mode | (bank << 6) | (sub << 3) | (register & 0x07);
    }

    protected void writeDirect(int bankIndex, int bits) throws IOException {
        masks[bankIndex] = bits;
        connection.write(new byte[] {(byte) control(bankIndex), (byte) bits, (byte) (bits >>> 8),
                (byte) (bits >>> 16), (byte) (bits >>> 24)});
    }

    protected void writeDuplexRaw(int bp1, int bp2) throws IOException {
        masks[0] = bp1;
        masks[1] = bp2;
        byte[] buf = new byte[9];
        buf[0] = (byte) control(0);
        for (int i = 0; i < 4; i++) {
            buf[1 + 2 * i] = (byte) (bp1 >>> (8 * i));
            buf[2 + 2 * i] = (byte) (bp2 >>> (8 * i));
        }
        connection.write(buf);
    }

    protected int current() {
        return mode != 0 ? masks[0] : masks[bank];
    }

    /**
     * Switches all segments off (one transaction).
     *
     * @throws IOException on I2C error
     */
    public void clear() throws IOException {
        writeSegments(0);
    }

    /**
     * Switches one segment on or off; the others keep their state. Updates the shadow copy and
     * writes all four segment bytes.
     *
     * @param segment segment number, 1–32 (S1–S32)
     * @param on      true to switch the segment on
     * @throws IllegalArgumentException if segment is outside 1–32
     * @throws IOException              on I2C error
     */
    public void setSegment(int segment, boolean on) throws IOException {
        if (segment < 1 || segment > SEGMENTS) throw new IllegalArgumentException("segment must be 1..32");
        int bit = 1 << (segment - 1);
        int bits = current();
        writeSegments(on ? bits | bit : bits & ~bit);
    }

    /**
     * Writes all 32 segments in one transaction. In duplex mode (Full interface) this loads
     * backplane 1 and keeps backplane 2.
     *
     * @param bits 32-bit mask; bit 0 = S1 … bit 31 = S32, 1 = on
     * @throws IOException on I2C error
     */
    public void writeSegments(int bits) throws IOException {
        if (mode != 0) writeDuplexRaw(bits, masks[1]);
        else writeDirect(bank, bits);
    }

    /**
     * Writes raw segment bytes into bank A, starting at register 0 (S1–S8, S9–S16, S17–S24,
     * S25–S32; bit 0 = lowest segment of the byte).
     *
     * @param data one to four bytes
     * @throws IllegalArgumentException if data is empty or longer than four bytes
     * @throws IOException              on I2C error
     */
    public void writeRaw(byte[] data) throws IOException {
        if (data.length < 1 || data.length > 4) throw new IllegalArgumentException("data must be 1..4 bytes");
        byte[] buf = new byte[1 + data.length];
        buf[0] = (byte) control(0);
        for (int i = 0; i < data.length; i++) {
            masks[0] = (masks[0] & ~(0xFF << (8 * i))) | ((data[i] & 0xFF) << (8 * i));
            buf[1 + i] = data[i];
        }
        connection.write(buf);
    }
}
