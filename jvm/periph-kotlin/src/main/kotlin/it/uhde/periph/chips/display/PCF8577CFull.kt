package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * PCF8577C — full driver: extends [PCF8577CMinimal] with duplex drive (64 segments), the two
 * display memories, cascade subaddressing, raw writes with an explicit segment byte vector and
 * the output-expander use.
 *
 * The driver keeps a shadow of both memories (direct drive: bank A / B, duplex: BP1 / BP2 — the
 * register layout is identical), so single-segment updates never read the chip. Switching MODE
 * does not rewrite the data.
 *
 * @param connection plain I2C connection bound to 0x3A
 */
class PCF8577CFull(connection: Connection) : PCF8577CMinimal(connection) {

    companion object {
        /** Longest data accepted by [writeRawAt] in one transaction. */
        const val MAX_DATA = 64
    }

    /**
     * Selects direct (32 segments) or duplex (64 segments) drive. Sends the control byte alone;
     * the segment registers are unchanged.
     *
     * @param duplex true for duplex drive (BP1 + BP2)
     */
    fun setMode(duplex: Boolean) {
        mode = if (duplex) MODE_BIT else 0
        connection.write(byteArrayOf(control(0).toByte()))
    }

    /**
     * Writes both backplane masks. In duplex mode this is one eight-byte transaction
     * `[bp1_0, bp2_0, bp1_1, bp2_1, …]`; in direct drive the data go to bank A ([bp1]) and bank B
     * ([bp2]) in two transactions.
     *
     * @param bp1 32-bit mask for backplane 1 (bit 0 = S1)
     * @param bp2 32-bit mask for backplane 2 (bit 0 = S1)
     */
    fun writeDuplex(bp1: Int, bp2: Int) {
        if (mode == 0) {
            writeDirect(0, bp1)
            writeDirect(1, bp2)
        } else {
            writeDuplexRaw(bp1, bp2)
        }
    }

    /**
     * Switches one segment of one backplane on or off.
     *
     * @param segment segment number, 1–32
     * @param backplane 1 or 2
     * @param on true to switch the segment on
     * @throws IllegalArgumentException if [segment] is outside 1–32 or [backplane] is not 1 or 2
     */
    fun setSegmentDuplex(segment: Int, backplane: Int, on: Boolean = true) {
        require(segment in 1..SEGMENTS) { "segment must be 1..32" }
        require(backplane == 1 || backplane == 2) { "backplane must be 1 or 2" }
        val bit = 1 shl (segment - 1)
        val m = intArrayOf(masks[0], masks[1])
        m[backplane - 1] = if (on) m[backplane - 1] or bit else m[backplane - 1] and bit.inv()
        writeDuplex(m[0], m[1])
    }

    /**
     * Loads one display memory without changing which one is displayed. Direct drive: bank 0 =
     * even registers, 1 = odd registers; in duplex mode bank 0 is backplane 1 and bank 1 is
     * backplane 2.
     *
     * @param bank 0 (bank A) or 1 (bank B)
     * @param bits 32-bit mask; bit 0 = S1
     * @throws IllegalArgumentException if [bank] is not 0 or 1
     */
    fun writeBank(bank: Int, bits: Int) {
        require(bank == 0 || bank == 1) { "bank must be 0 or 1" }
        if (mode != 0) {
            val m = intArrayOf(masks[0], masks[1])
            m[bank] = bits
            writeDuplexRaw(m[0], m[1])
        } else {
            writeDirect(bank, bits)
        }
    }

    /**
     * Displays bank A or B (direct drive). Sends the control byte alone, so the segment data stay
     * untouched.
     *
     * @param bank 0 (bank A, even registers) or 1 (bank B, odd registers)
     * @throws IllegalArgumentException if [bank] is not 0 or 1
     */
    fun showBank(bank: Int) {
        require(bank == 0 || bank == 1) { "bank must be 0 or 1" }
        this.bank = bank
        connection.write(byteArrayOf(control(0).toByte()))
    }

    /**
     * Selects the cascaded device for the following writes (SBV bits V5:V3 of every following
     * control byte). Makes no bus access; the shadow copy is shared by all subaddresses.
     *
     * @param subaddress 0–7
     * @throws IllegalArgumentException if [subaddress] is outside 0–7
     */
    fun setSubaddress(subaddress: Int) {
        require(subaddress in 0..7) { "subaddress must be 0..7" }
        sub = subaddress
    }

    /**
     * Writes raw segment bytes starting at an explicit segment byte vector. The control byte
     * carries the current MODE and BANK bits and [sbv] (V5:V0 = subaddress shl 3 or register);
     * the vector auto-increments per byte and rolls over across cascaded devices. The shadow copy
     * is not updated. Empty [data] sends the control byte only.
     *
     * @param sbv segment byte vector, 0–63
     * @param data segment bytes (at most [MAX_DATA])
     * @throws IllegalArgumentException if an argument is out of range
     */
    fun writeRawAt(sbv: Int, data: ByteArray) {
        require(sbv in 0..63) { "sbv must be 0..63" }
        require(data.size <= MAX_DATA) { "data must be at most 64 bytes" }
        val buf = ByteArray(1 + data.size)
        buf[0] = (mode or (bank shl 6) or sbv).toByte()
        data.copyInto(buf, 1)
        connection.write(buf)
    }

    /**
     * Uses the segment outputs as an I2C output expander. Identical to [writeSegments]; a 1
     * drives the output active in the LCD sense (LCD bias levels apply, not logic levels).
     *
     * @param bits 32-bit mask; bit 0 = S1
     */
    fun outputExpander(bits: Int) {
        writeSegments(bits)
    }
}
