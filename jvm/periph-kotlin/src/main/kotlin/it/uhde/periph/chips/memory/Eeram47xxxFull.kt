package it.uhde.periph.chips.memory

import it.uhde.periph.connection.RegisterConnection

/**
 * 47XXX — full driver. Extends [Eeram47xxxMinimal] with sequential
 * read/write/fill split into bus-sized chunks, the STATUS register (array
 * modified, Auto-Store enable, block protect, event flag) and the software
 * Store / Recall commands.
 *
 * Ranges that would run past the last address are rejected instead of
 * silently wrapping to 0x000 as the hardware would do.
 *
 * @param connection I²C connection with `regBytes` = 2, bound to the SRAM address (0x50-0x56)
 * @param size       array size in bytes: 512 or 2048
 * @param control    I²C connection with `regBytes` = 1, bound to the control address
 *                   (0x18, 0x1A, 0x1C or 0x1E; SRAM address - 0x38)
 */
class Eeram47xxxFull(
    connection: RegisterConnection,
    size: Int,
    private val control: RegisterConnection
) : Eeram47xxxMinimal(connection, size) {

    companion object {
        private const val REG_STATUS = 0x00
        private const val REG_COMMAND = 0x55
        private const val CMD_STORE = 0x33
        private const val CMD_RECALL = 0xDD
        private const val AM = 0x80
        private const val BP_MASK = 0x1C
        private const val ASE = 0x02
        private const val EVENT = 0x01
    }

    /** Maximum data bytes per bus transaction (default 30; at least 1). */
    var maxChunk: Int = 30
        set(value) {
            require(value >= 1) { "maxChunk must be >= 1" }
            field = value
        }

    private fun checkRange(address: Int, length: Int) {
        require(length >= 0 && address >= 0 && address.toLong() + length <= size) { "range outside array" }
    }

    /** Array size in bytes (512 or 2048). */
    fun size(): Int = size

    /**
     * Sequential read, split into transactions of at most [maxChunk] bytes.
     *
     * @param address starting address
     * @param length  number of bytes
     * @return the bytes read
     */
    fun read(address: Int, length: Int): ByteArray {
        checkRange(address, length)
        val out = ByteArray(length)
        var done = 0
        while (done < length) {
            val n = minOf(maxChunk, length - done)
            connection.read(address + done, n).copyInto(out, done, 0, n)
            done += n
        }
        return out
    }

    /**
     * Sequential write, split into transactions of at most [maxChunk] bytes; no delay between chunks.
     *
     * @param address starting address
     * @param data    bytes to write
     */
    fun write(address: Int, data: ByteArray) {
        checkRange(address, data.size)
        var done = 0
        while (done < data.size) {
            val n = minOf(maxChunk, data.size - done)
            connection.write(address + done, data.copyOfRange(done, done + n))
            done += n
        }
    }

    /**
     * Write [value] over a range, in chunk-sized transactions.
     *
     * @param address starting address
     * @param length  number of bytes
     * @param value   byte value 0-255 (default 0)
     */
    fun fill(address: Int, length: Int, value: Int = 0) {
        checkRange(address, length)
        var done = 0
        while (done < length) {
            val n = minOf(maxChunk, length - done)
            connection.write(address + done, ByteArray(n) { value.toByte() })
            done += n
        }
    }

    /** Read the STATUS register (bit 7 AM, bits 4:2 BP, bit 1 ASE, bit 0 EVENT). */
    fun readStatus(): Int = control.read(REG_STATUS, 1)[0].toInt() and 0xFF

    private fun writeStatus(value: Int) {
        control.write(REG_STATUS, byteArrayOf(value.toByte()))
        Thread.sleep(1) // TWC <= 1 ms
    }

    /** Whether the SRAM was written since the last Store/Recall (AM bit). */
    fun arrayModified(): Boolean = readStatus() and AM != 0

    /** Whether Auto-Store on power-down is enabled (ASE bit). */
    fun autoStoreEnabled(): Boolean = readStatus() and ASE != 0

    /**
     * Enable or disable Auto-Store (read-modify-write of STATUS); waits TWC (1 ms).
     *
     * @param enable true to enable
     */
    fun setAutoStore(enable: Boolean) {
        val s = readStatus() and (BP_MASK or ASE or EVENT)
        writeStatus(if (enable) s or ASE else s and ASE.inv())
    }

    /** Whether a Hardware Store pulse was detected on HS (EVENT bit). */
    fun event(): Boolean = readStatus() and EVENT != 0

    /** Clear the EVENT flag (read-modify-write of STATUS); waits TWC (1 ms). */
    fun clearEvent() {
        writeStatus(readStatus() and (BP_MASK or ASE))
    }

    /** Block-protect setting BP2:BP0: 0 (none) to 7 (whole array); 1 = upper 1/64 ... 6 = upper 1/2. */
    fun blockProtect(): Int = (readStatus() and BP_MASK) shr 2

    /**
     * Write the block-protect bits BP2:BP0; waits TWC (1 ms).
     *
     * @param bp 0 (none) to 7 (whole array)
     */
    fun setBlockProtect(bp: Int) {
        require(bp in 0..7) { "bp must be 0-7" }
        writeStatus((readStatus() and (ASE or EVENT)) or (bp shl 2))
    }

    /** Software Store (SRAM to EEPROM); waits TSTORE (8 ms for 512 bytes, 25 ms for 2048 bytes). */
    fun store() {
        control.write(REG_COMMAND, byteArrayOf(CMD_STORE.toByte()))
        Thread.sleep(if (size == 512) 8L else 25L)
    }

    /** Software Recall (EEPROM to SRAM); waits TRECALL (2 ms for 512 bytes, 5 ms for 2048 bytes). */
    fun recall() {
        control.write(REG_COMMAND, byteArrayOf(CMD_RECALL.toByte()))
        Thread.sleep(if (size == 512) 2L else 5L)
    }
}
