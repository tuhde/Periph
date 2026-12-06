package it.uhde.periph.chips.memory

import groovy.transform.CompileStatic
import it.uhde.periph.connection.RegisterConnection

/**
 * 47XXX — full driver. Extends {@link Eeram47xxxMinimal} with sequential
 * read/write/fill split into bus-sized chunks, the STATUS register (array
 * modified, Auto-Store enable, block protect, event flag) and the software
 * Store / Recall commands.
 *
 * Ranges that would run past the last address are rejected instead of
 * silently wrapping to 0x000 as the hardware would do.
 */
@CompileStatic
class Eeram47xxxFull extends Eeram47xxxMinimal {

    private static final int REG_STATUS = 0x00
    private static final int REG_COMMAND = 0x55
    private static final int CMD_STORE = 0x33
    private static final int CMD_RECALL = 0xDD
    private static final int AM = 0x80
    private static final int BP_MASK = 0x1C
    private static final int ASE = 0x02
    private static final int EVENT = 0x01

    private final RegisterConnection control
    private int maxChunk = 30

    /**
     * Construct the full driver.
     *
     * @param connection I²C connection with regBytes = 2, bound to the SRAM address (0x50-0x56)
     * @param size       array size in bytes: 512 or 2048
     * @param control    I²C connection with regBytes = 1, bound to the control address
     *                   (0x18, 0x1A, 0x1C or 0x1E; SRAM address - 0x38)
     */
    Eeram47xxxFull(RegisterConnection connection, int size, RegisterConnection control) {
        super(connection, size)
        this.control = control
    }

    /**
     * Maximum data bytes per bus transaction (default 30).
     *
     * @return the chunk size
     */
    int getMaxChunk() { maxChunk }

    /**
     * Set the maximum data bytes per bus transaction.
     *
     * @param maxChunk 1 or more
     */
    void setMaxChunk(int maxChunk) {
        if (maxChunk < 1) throw new IllegalArgumentException('maxChunk must be >= 1')
        this.maxChunk = maxChunk
    }

    private void checkRange(int address, int length) {
        if (length < 0 || address < 0 || (long) address + length > size) {
            throw new IllegalArgumentException('range outside array')
        }
    }

    /**
     * Array size in bytes.
     *
     * @return 512 or 2048
     */
    int size() { size }

    /**
     * Sequential read, split into transactions of at most maxChunk bytes.
     *
     * @param address starting address
     * @param length  number of bytes
     * @return the bytes read
     */
    byte[] read(int address, int length) {
        checkRange(address, length)
        byte[] out = new byte[length]
        int done = 0
        while (done < length) {
            int n = Math.min(maxChunk, length - done)
            byte[] part = connection.read(address + done, n)
            System.arraycopy(part, 0, out, done, n)
            done += n
        }
        out
    }

    /**
     * Sequential write, split into transactions of at most maxChunk bytes; no delay between chunks.
     *
     * @param address starting address
     * @param data    bytes to write
     */
    void write(int address, byte[] data) {
        checkRange(address, data.length)
        int done = 0
        while (done < data.length) {
            int n = Math.min(maxChunk, data.length - done)
            byte[] chunk = new byte[n]
            System.arraycopy(data, done, chunk, 0, n)
            connection.write(address + done, chunk)
            done += n
        }
    }

    /**
     * Write value over a range, in chunk-sized transactions.
     *
     * @param address starting address
     * @param length  number of bytes
     * @param value   byte value 0-255 (default 0)
     */
    void fill(int address, int length, int value = 0) {
        checkRange(address, length)
        int done = 0
        while (done < length) {
            int n = Math.min(maxChunk, length - done)
            byte[] chunk = new byte[n]
            Arrays.fill(chunk, (byte) value)
            connection.write(address + done, chunk)
            done += n
        }
    }

    /**
     * Read the STATUS register.
     *
     * @return STATUS byte (bit 7 AM, bits 4:2 BP, bit 1 ASE, bit 0 EVENT)
     */
    int readStatus() { control.read(REG_STATUS, 1)[0] & 0xFF }

    private void writeStatus(int value) {
        control.write(REG_STATUS, [(byte) value] as byte[])
        Thread.sleep(1L) // TWC <= 1 ms
    }

    /**
     * Whether the SRAM was written since the last Store/Recall (AM bit).
     *
     * @return true if modified
     */
    boolean arrayModified() { (readStatus() & AM) != 0 }

    /**
     * Whether Auto-Store on power-down is enabled (ASE bit).
     *
     * @return true if enabled
     */
    boolean autoStoreEnabled() { (readStatus() & ASE) != 0 }

    /**
     * Enable or disable Auto-Store (read-modify-write of STATUS); waits TWC (1 ms).
     *
     * @param enable true to enable
     */
    void setAutoStore(boolean enable) {
        int s = readStatus() & (BP_MASK | ASE | EVENT)
        writeStatus(enable ? (s | ASE) : (s & ~ASE))
    }

    /**
     * Whether a Hardware Store pulse was detected on HS (EVENT bit).
     *
     * @return true if the event flag is set
     */
    boolean event() { (readStatus() & EVENT) != 0 }

    /**
     * Clear the EVENT flag (read-modify-write of STATUS); waits TWC (1 ms).
     */
    void clearEvent() {
        writeStatus(readStatus() & (BP_MASK | ASE))
    }

    /**
     * Block-protect setting BP2:BP0.
     *
     * @return 0 (none) to 7 (whole array); 1 = upper 1/64 ... 6 = upper 1/2
     */
    int blockProtect() { (readStatus() & BP_MASK) >> 2 }

    /**
     * Write the block-protect bits BP2:BP0; waits TWC (1 ms).
     *
     * @param bp 0 (none) to 7 (whole array)
     */
    void setBlockProtect(int bp) {
        if (bp < 0 || bp > 7) throw new IllegalArgumentException('bp must be 0-7')
        writeStatus((readStatus() & (ASE | EVENT)) | (bp << 2))
    }

    /**
     * Software Store (SRAM to EEPROM); waits TSTORE (8 ms for 512 bytes, 25 ms for 2048 bytes).
     */
    void store() {
        control.write(REG_COMMAND, [(byte) CMD_STORE] as byte[])
        Thread.sleep(size == 512 ? 8L : 25L)
    }

    /**
     * Software Recall (EEPROM to SRAM); waits TRECALL (2 ms for 512 bytes, 5 ms for 2048 bytes).
     */
    void recall() {
        control.write(REG_COMMAND, [(byte) CMD_RECALL] as byte[])
        Thread.sleep(size == 512 ? 2L : 5L)
    }
}
