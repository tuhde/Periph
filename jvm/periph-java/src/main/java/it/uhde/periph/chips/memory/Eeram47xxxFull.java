package it.uhde.periph.chips.memory;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * 47XXX — full driver. Extends {@link Eeram47xxxMinimal} with sequential
 * read/write/fill split into bus-sized chunks, the STATUS register (array
 * modified, Auto-Store enable, block protect, event flag) and the software
 * Store / Recall commands.
 *
 * <p>Ranges that would run past the last address are rejected instead of
 * silently wrapping to 0x000 as the hardware would do.
 */
public class Eeram47xxxFull extends Eeram47xxxMinimal {

    private static final int REG_STATUS = 0x00;
    private static final int REG_COMMAND = 0x55;
    private static final int CMD_STORE = 0x33;
    private static final int CMD_RECALL = 0xDD;
    private static final int AM = 0x80;
    private static final int BP_MASK = 0x1C;
    private static final int ASE = 0x02;
    private static final int EVENT = 0x01;

    private final RegisterConnection control;
    private int maxChunk = 30;

    /**
     * Construct the full driver.
     *
     * @param connection I²C connection with {@code regBytes} = 2, bound to the SRAM address (0x50-0x56)
     * @param size       array size in bytes: 512 or 2048
     * @param control    I²C connection with {@code regBytes} = 1, bound to the control address
     *                   (0x18, 0x1A, 0x1C or 0x1E; SRAM address - 0x38)
     */
    public Eeram47xxxFull(RegisterConnection connection, int size, RegisterConnection control) {
        super(connection, size);
        this.control = control;
    }

    /**
     * Maximum data bytes per bus transaction (default 30).
     *
     * @return the chunk size
     */
    public int getMaxChunk() { return maxChunk; }

    /**
     * Set the maximum data bytes per bus transaction.
     *
     * @param maxChunk 1 or more (Arduino Wire limits transfers to 32 bytes including the 2 address bytes)
     */
    public void setMaxChunk(int maxChunk) {
        if (maxChunk < 1) throw new IllegalArgumentException("maxChunk must be >= 1");
        this.maxChunk = maxChunk;
    }

    private void checkRange(int address, int length) {
        if (length < 0 || address < 0 || (long) address + length > size) {
            throw new IllegalArgumentException("range outside array");
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /**
     * Array size in bytes.
     *
     * @return 512 or 2048
     */
    public int size() { return size; }

    /**
     * Sequential read, split into transactions of at most {@link #getMaxChunk()} bytes.
     *
     * @param address starting address
     * @param length  number of bytes
     * @return the bytes read
     * @throws IOException on I²C error
     * @throws IllegalArgumentException if address..address+length is not inside the array
     */
    public byte[] read(int address, int length) throws IOException {
        checkRange(address, length);
        byte[] out = new byte[length];
        int done = 0;
        while (done < length) {
            int n = Math.min(maxChunk, length - done);
            byte[] part = connection.read(address + done, n);
            System.arraycopy(part, 0, out, done, n);
            done += n;
        }
        return out;
    }

    /**
     * Sequential write, split into transactions of at most {@link #getMaxChunk()} bytes; no delay between chunks.
     *
     * @param address starting address
     * @param data    bytes to write
     * @throws IOException on I²C error
     * @throws IllegalArgumentException if address..address+data.length is not inside the array
     */
    public void write(int address, byte[] data) throws IOException {
        checkRange(address, data.length);
        int done = 0;
        while (done < data.length) {
            int n = Math.min(maxChunk, data.length - done);
            byte[] chunk = new byte[n];
            System.arraycopy(data, done, chunk, 0, n);
            connection.write(address + done, chunk);
            done += n;
        }
    }

    /**
     * Write {@code value} over a range, in chunk-sized transactions.
     *
     * @param address starting address
     * @param length  number of bytes
     * @param value   byte value 0-255
     * @throws IOException on I²C error
     * @throws IllegalArgumentException if address..address+length is not inside the array
     */
    public void fill(int address, int length, int value) throws IOException {
        checkRange(address, length);
        int done = 0;
        while (done < length) {
            int n = Math.min(maxChunk, length - done);
            byte[] chunk = new byte[n];
            java.util.Arrays.fill(chunk, (byte) value);
            connection.write(address + done, chunk);
            done += n;
        }
    }

    /**
     * Write zeros over a range.
     *
     * @param address starting address
     * @param length  number of bytes
     * @throws IOException on I²C error
     */
    public void fill(int address, int length) throws IOException {
        fill(address, length, 0);
    }

    /**
     * Read the STATUS register.
     *
     * @return STATUS byte (bit 7 AM, bits 4:2 BP, bit 1 ASE, bit 0 EVENT)
     * @throws IOException on I²C error
     */
    public int readStatus() throws IOException {
        return control.read(REG_STATUS, 1)[0] & 0xFF;
    }

    private void writeStatus(int value) throws IOException {
        control.write(REG_STATUS, new byte[]{(byte) value});
        sleep(1); // TWC <= 1 ms
    }

    /**
     * Whether the SRAM was written since the last Store/Recall (AM bit).
     *
     * @return true if modified
     * @throws IOException on I²C error
     */
    public boolean arrayModified() throws IOException { return (readStatus() & AM) != 0; }

    /**
     * Whether Auto-Store on power-down is enabled (ASE bit).
     *
     * @return true if enabled
     * @throws IOException on I²C error
     */
    public boolean autoStoreEnabled() throws IOException { return (readStatus() & ASE) != 0; }

    /**
     * Enable or disable Auto-Store (read-modify-write of STATUS); waits TWC (1 ms).
     *
     * @param enable true to enable
     * @throws IOException on I²C error
     */
    public void setAutoStore(boolean enable) throws IOException {
        int s = readStatus() & (BP_MASK | ASE | EVENT);
        s = enable ? (s | ASE) : (s & ~ASE);
        writeStatus(s);
    }

    /**
     * Whether a Hardware Store pulse was detected on HS (EVENT bit).
     *
     * @return true if the event flag is set
     * @throws IOException on I²C error
     */
    public boolean event() throws IOException { return (readStatus() & EVENT) != 0; }

    /**
     * Clear the EVENT flag (read-modify-write of STATUS); waits TWC (1 ms).
     *
     * @throws IOException on I²C error
     */
    public void clearEvent() throws IOException {
        writeStatus(readStatus() & (BP_MASK | ASE));
    }

    /**
     * Block-protect setting BP2:BP0.
     *
     * @return 0 (none) to 7 (whole array); 1 = upper 1/64 ... 6 = upper 1/2
     * @throws IOException on I²C error
     */
    public int blockProtect() throws IOException { return (readStatus() & BP_MASK) >> 2; }

    /**
     * Write the block-protect bits BP2:BP0; waits TWC (1 ms).
     *
     * @param bp 0 (none) to 7 (whole array)
     * @throws IOException on I²C error
     * @throws IllegalArgumentException if bp is outside 0-7
     */
    public void setBlockProtect(int bp) throws IOException {
        if (bp < 0 || bp > 7) throw new IllegalArgumentException("bp must be 0-7");
        writeStatus((readStatus() & (ASE | EVENT)) | (bp << 2));
    }

    /**
     * Software Store (SRAM to EEPROM); waits TSTORE (8 ms for 512 bytes, 25 ms for 2048 bytes).
     *
     * @throws IOException on I²C error
     */
    public void store() throws IOException {
        control.write(REG_COMMAND, new byte[]{(byte) CMD_STORE});
        sleep(size == 512 ? 8 : 25);
    }

    /**
     * Software Recall (EEPROM to SRAM); waits TRECALL (2 ms for 512 bytes, 5 ms for 2048 bytes).
     *
     * @throws IOException on I²C error
     */
    public void recall() throws IOException {
        control.write(REG_COMMAND, new byte[]{(byte) CMD_RECALL});
        sleep(size == 512 ? 2 : 5);
    }
}
