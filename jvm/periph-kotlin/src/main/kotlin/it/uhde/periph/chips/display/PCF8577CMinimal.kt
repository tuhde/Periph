package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * PCF8577C — 32/64-segment LCD direct/duplex driver (NXP), minimal driver.
 *
 * Drives a 32-segment direct-drive LCD. The chip is write-only over I2C (fixed address 0x3A);
 * every transaction is `[control byte] [segment byte]…`, where the control byte is
 * `MODE BANK V5..V0` (direct/duplex, displayed bank, segment byte vector). The driver uses the
 * plain [Connection] `write` call only.
 *
 * The constructor blanks the display in one transaction: control byte 0x00 (direct drive, bank
 * A, subaddress 0) followed by four zero bytes. Wait at least 1 ms after power-on before
 * constructing it.
 *
 * @param connection plain I2C connection bound to 0x3A
 */
open class PCF8577CMinimal(protected val connection: Connection) {

    companion object {
        /** Fixed 7-bit I2C address. */
        const val I2C_ADDRESS = 0x3A
        /** Number of segments of one device. */
        const val SEGMENTS = 32

        internal const val MODE_BIT = 0x80
    }

    /** 0x80 for duplex, 0 for direct drive. */
    protected var mode = 0
    /** Displayed bank (direct drive), 0 or 1. */
    protected var bank = 0
    /** Cascade subaddress (control byte V5:V3). */
    protected var sub = 0
    /** Shadow of the even (bank A / BP1) and odd (bank B / BP2) registers. */
    protected val masks = IntArray(2)

    init {
        writeDirect(0, 0)
    }

    protected fun control(register: Int): Int = mode or (bank shl 6) or (sub shl 3) or (register and 0x07)

    protected fun writeDirect(bankIndex: Int, bits: Int) {
        masks[bankIndex] = bits
        connection.write(byteArrayOf(control(bankIndex).toByte(), bits.toByte(), (bits ushr 8).toByte(),
            (bits ushr 16).toByte(), (bits ushr 24).toByte()))
    }

    protected fun writeDuplexRaw(bp1: Int, bp2: Int) {
        masks[0] = bp1
        masks[1] = bp2
        val buf = ByteArray(9)
        buf[0] = control(0).toByte()
        for (i in 0 until 4) {
            buf[1 + 2 * i] = (bp1 ushr (8 * i)).toByte()
            buf[2 + 2 * i] = (bp2 ushr (8 * i)).toByte()
        }
        connection.write(buf)
    }

    protected fun current(): Int = if (mode != 0) masks[0] else masks[bank]

    /** Switches all segments off (one transaction). */
    fun clear() {
        writeSegments(0)
    }

    /**
     * Switches one segment on or off; the others keep their state. Updates the shadow copy and
     * writes all four segment bytes.
     *
     * @param segment segment number, 1–32 (S1–S32)
     * @param on true to switch the segment on
     * @throws IllegalArgumentException if [segment] is outside 1–32
     */
    fun setSegment(segment: Int, on: Boolean = true) {
        require(segment in 1..SEGMENTS) { "segment must be 1..32" }
        val bit = 1 shl (segment - 1)
        val bits = current()
        writeSegments(if (on) bits or bit else bits and bit.inv())
    }

    /**
     * Writes all 32 segments in one transaction. In duplex mode (Full interface) this loads
     * backplane 1 and keeps backplane 2.
     *
     * @param bits 32-bit mask; bit 0 = S1 … bit 31 = S32, 1 = on
     */
    fun writeSegments(bits: Int) {
        if (mode != 0) writeDuplexRaw(bits, masks[1]) else writeDirect(bank, bits)
    }

    /**
     * Writes raw segment bytes into bank A, starting at register 0 (S1–S8, S9–S16, S17–S24,
     * S25–S32; bit 0 = lowest segment of the byte).
     *
     * @param data one to four bytes
     * @throws IllegalArgumentException if [data] is empty or longer than four bytes
     */
    fun writeRaw(data: ByteArray) {
        require(data.size in 1..4) { "data must be 1..4 bytes" }
        val buf = ByteArray(1 + data.size)
        buf[0] = control(0).toByte()
        for (i in data.indices) {
            masks[0] = (masks[0] and (0xFF shl (8 * i)).inv()) or ((data[i].toInt() and 0xFF) shl (8 * i))
            buf[1 + i] = data[i]
        }
        connection.write(buf)
    }
}
