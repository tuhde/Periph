package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * PCF8577C — full driver: extends {@link PCF8577CMinimal} with duplex drive (64 segments), the
 * two display memories, cascade subaddressing, raw writes with an explicit segment byte vector
 * and the output-expander use.
 *
 * <p>The driver keeps a shadow of both memories (direct drive: bank A / B, duplex: BP1 / BP2 —
 * the register layout is identical), so single-segment updates never read the chip. Switching
 * MODE does not rewrite the data.
 */
public class PCF8577CFull extends PCF8577CMinimal {

    /** Longest data accepted by {@link #writeRawAt} in one transaction. */
    public static final int MAX_DATA = 64;

    /**
     * Creates the driver and blanks the display (see {@link PCF8577CMinimal}).
     *
     * @param connection plain I2C connection bound to 0x3A
     * @throws IOException on I2C error
     */
    public PCF8577CFull(Connection connection) throws IOException {
        super(connection);
    }

    /**
     * Selects direct (32 segments) or duplex (64 segments) drive. Sends the control byte alone;
     * the segment registers are unchanged.
     *
     * @param duplex true for duplex drive (BP1 + BP2)
     * @throws IOException on I2C error
     */
    public void setMode(boolean duplex) throws IOException {
        mode = duplex ? MODE_BIT : 0;
        connection.write(new byte[] {(byte) control(0)});
    }

    /**
     * Writes both backplane masks. In duplex mode this is one eight-byte transaction
     * {@code [bp1_0, bp2_0, bp1_1, bp2_1, …]}; in direct drive the data go to bank A
     * ({@code bp1}) and bank B ({@code bp2}) in two transactions.
     *
     * @param bp1 32-bit mask for backplane 1 (bit 0 = S1)
     * @param bp2 32-bit mask for backplane 2 (bit 0 = S1)
     * @throws IOException on I2C error
     */
    public void writeDuplex(int bp1, int bp2) throws IOException {
        if (mode == 0) {
            writeDirect(0, bp1);
            writeDirect(1, bp2);
        } else {
            writeDuplexRaw(bp1, bp2);
        }
    }

    /**
     * Switches one segment of one backplane on or off.
     *
     * @param segment   segment number, 1–32
     * @param backplane 1 or 2
     * @param on        true to switch the segment on
     * @throws IllegalArgumentException if segment is outside 1–32 or backplane is not 1 or 2
     * @throws IOException              on I2C error
     */
    public void setSegmentDuplex(int segment, int backplane, boolean on) throws IOException {
        if (segment < 1 || segment > SEGMENTS) throw new IllegalArgumentException("segment must be 1..32");
        if (backplane != 1 && backplane != 2) throw new IllegalArgumentException("backplane must be 1 or 2");
        int bit = 1 << (segment - 1);
        int[] m = {masks[0], masks[1]};
        m[backplane - 1] = on ? m[backplane - 1] | bit : m[backplane - 1] & ~bit;
        writeDuplex(m[0], m[1]);
    }

    /**
     * Loads one display memory without changing which one is displayed. Direct drive: bank 0 =
     * even registers, 1 = odd registers; in duplex mode bank 0 is backplane 1 and bank 1 is
     * backplane 2.
     *
     * @param bank 0 (bank A) or 1 (bank B)
     * @param bits 32-bit mask; bit 0 = S1
     * @throws IllegalArgumentException if bank is not 0 or 1
     * @throws IOException              on I2C error
     */
    public void writeBank(int bank, int bits) throws IOException {
        if (bank != 0 && bank != 1) throw new IllegalArgumentException("bank must be 0 or 1");
        if (mode != 0) {
            int[] m = {masks[0], masks[1]};
            m[bank] = bits;
            writeDuplexRaw(m[0], m[1]);
        } else {
            writeDirect(bank, bits);
        }
    }

    /**
     * Displays bank A or B (direct drive). Sends the control byte alone, so the segment data stay
     * untouched.
     *
     * @param bank 0 (bank A, even registers) or 1 (bank B, odd registers)
     * @throws IllegalArgumentException if bank is not 0 or 1
     * @throws IOException              on I2C error
     */
    public void showBank(int bank) throws IOException {
        if (bank != 0 && bank != 1) throw new IllegalArgumentException("bank must be 0 or 1");
        this.bank = bank;
        connection.write(new byte[] {(byte) control(0)});
    }

    /**
     * Selects the cascaded device for the following writes (SBV bits V5:V3 of every following
     * control byte). Makes no bus access; the shadow copy is shared by all subaddresses.
     *
     * @param subaddress 0–7
     * @throws IllegalArgumentException if subaddress is outside 0–7
     */
    public void setSubaddress(int subaddress) {
        if (subaddress < 0 || subaddress > 7) throw new IllegalArgumentException("subaddress must be 0..7");
        this.sub = subaddress;
    }

    /**
     * Writes raw segment bytes starting at an explicit segment byte vector. The control byte
     * carries the current MODE and BANK bits and {@code sbv} (V5:V0 = subaddress &lt;&lt; 3 |
     * register); the vector auto-increments per byte and rolls over across cascaded devices. The
     * shadow copy is not updated. Empty data sends the control byte only.
     *
     * @param sbv  segment byte vector, 0–63
     * @param data segment bytes (at most {@link #MAX_DATA})
     * @throws IllegalArgumentException if an argument is out of range
     * @throws IOException              on I2C error
     */
    public void writeRawAt(int sbv, byte[] data) throws IOException {
        if (sbv < 0 || sbv > 63) throw new IllegalArgumentException("sbv must be 0..63");
        if (data.length > MAX_DATA) throw new IllegalArgumentException("data must be at most 64 bytes");
        byte[] buf = new byte[1 + data.length];
        buf[0] = (byte) (mode | (bank << 6) | sbv);
        System.arraycopy(data, 0, buf, 1, data.length);
        connection.write(buf);
    }

    /**
     * Uses the segment outputs as an I2C output expander. Identical to {@link #writeSegments}; a
     * 1 drives the output active in the LCD sense (LCD bias levels apply, not logic levels).
     *
     * @param bits 32-bit mask; bit 0 = S1
     * @throws IOException on I2C error
     */
    public void outputExpander(int bits) throws IOException {
        writeSegments(bits);
    }
}
