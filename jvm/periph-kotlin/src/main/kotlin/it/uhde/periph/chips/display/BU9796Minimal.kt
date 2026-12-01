package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * BU9796 (BU97960MUV) — low duty LCD segment driver, ROHM — minimal interface.
 *
 * 1/8 duty (SEG0–SEG14 × COM0–COM7, up to 120 segments, 1/4 bias) or 1/4
 * duty (up to 76 segments, 1/3 bias) with a 15-byte display RAM, a 32-step
 * electrical volume register (EVR) for the contrast and a selectable frame
 * frequency. Fixed I²C address 0x3E.
 *
 * Every command byte carries a C bit (bit 7): 1 = another command follows,
 * 0 = display data follows. The driver keeps a 15-byte shadow of the display
 * RAM (one byte per DDRAM address, bit n = COMn in 1/8 duty).
 *
 * Construction runs the datasheet start sequence: software reset, 80 Hz,
 * EVR 0, 1/8 duty and 1/4 bias, all 15 RAM bytes cleared, then display on
 * (frame inversion) and a two-frame wait.
 *
 * @param connection configured I²C connection bound to 0x3E
 */
open class BU9796Minimal(protected val connection: Connection) {

    companion object {
        /** Fixed 7-bit I²C address. */
        const val DEFAULT_ADDRESS = 0x3E

        /** Segment columns (display RAM bytes). */
        const val SEGMENTS = 15

        /** Common lines in 1/8 duty. */
        const val COMMONS = 8

        /** Scale for every wait in percent (default 100; tests set 0 to skip the sleeps). */
        @Volatile
        @JvmStatic
        var waitPercent: Int = 100

        internal const val ICSET = 0xF0
        internal const val ICSET_RESET = 0xF2
        internal const val ICSET_FRAME_INV = 0x04
        internal const val ICSET_DISPLAY_ON = 0x01
        internal const val DISCTL = 0xE2
        internal const val EVRSET = 0xC0
        internal const val MODESET = 0xFC
        internal const val APCTL = 0xF8
        internal const val ADSET_READ = 0x80

        /** Waits two nominal frames: covers one frame at the slowest oscillator spread. */
        internal fun frameWait(hz: Int) {
            val scaled = ((2000L + hz - 1) / hz) * waitPercent / 100
            if (scaled <= 0) return
            try {
                Thread.sleep(scaled)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        internal fun checkSegCom(seg: Int, com: Int) {
            require(seg in 0 until SEGMENTS) { "seg must be 0-14" }
            require(com in 0 until COMMONS) { "com must be 0-7" }
        }
    }

    protected val shadow = ByteArray(SEGMENTS)
    protected var display = true
    protected var frameInversion = true
    protected var duty8 = true
    protected var hz = 80

    init {
        val seq = ByteArray(5 + SEGMENTS)
        seq[0] = ICSET_RESET.toByte()
        seq[1] = DISCTL.toByte()
        seq[2] = EVRSET.toByte()
        seq[3] = MODESET.toByte()
        connection.write(seq)
        connection.write(byteArrayOf(icset().toByte()))
        frameWait(hz)
    }

    protected fun icset(): Int =
        ICSET or (if (frameInversion) ICSET_FRAME_INV else 0) or (if (display) ICSET_DISPLAY_ON else 0)

    protected fun resetState() {
        display = false
        frameInversion = true
        duty8 = true
        hz = 80
    }

    protected fun writeData(address: Int, len: Int) {
        val buf = ByteArray(1 + len)
        buf[0] = address.toByte() // ADSET with C = 0: display data follows
        shadow.copyInto(buf, 1, address, address + len)
        connection.write(buf)
    }

    /** Zero all 15 RAM bytes (all segments off) and the shadow RAM. */
    fun clear() {
        shadow.fill(0)
        writeData(0, SEGMENTS)
    }

    /**
     * Write display data starting at a DDRAM address (ADSET + data); the bytes
     * are also copied into the shadow RAM.
     *
     * @param address DDRAM address, 0–14
     * @param data bytes (1/8 duty: one per segment column, bit n = COMn); address + size ≤ 15
     * @throws IllegalArgumentException if the range exceeds the RAM
     */
    fun writeRaw(address: Int, data: ByteArray) {
        require(address in 0 until SEGMENTS && address + data.size <= SEGMENTS) {
            "address + data.size must be within 0-15"
        }
        data.copyInto(shadow, address)
        writeData(address, data.size)
    }

    /**
     * Set or clear one segment in the shadow RAM and write its column.
     *
     * @param seg segment column, 0–14
     * @param com common line, 0–7
     * @param on true lights the segment, false clears it
     * @throws IllegalArgumentException if seg or com is out of range
     */
    fun setSegment(seg: Int, com: Int, on: Boolean = true) {
        checkSegCom(seg, com)
        val bit = 1 shl com
        shadow[seg] = (if (on) shadow[seg].toInt() or bit else shadow[seg].toInt() and bit.inv()).toByte()
        writeData(seg, 1)
    }

    /** Write the whole 15-byte shadow RAM in one transaction. */
    fun update() {
        writeData(0, SEGMENTS)
    }
}
