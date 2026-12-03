package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * PCF8566 — 24 x 4 universal LCD segment driver (NXP), minimal driver.
 *
 * Drives an LCD with up to four backplanes and 24 segments (up to twelve 7-segment digits).
 * The chip is write-only over I2C (0x3E with SA0 = VSS, 0x3F with SA0 = VDD); every
 * transaction is `[command byte]… [data byte]…`, where bit 7 of a command byte (C) marks
 * whether another command follows. The driver uses the plain [Connection] `write` call only.
 *
 * The constructor runs the initialization sequence in one transaction: mode set 0xC8 (1:4
 * multiplex, 1/3 bias, display enabled, normal power, continued) and load data pointer 0
 * followed by 12 zero bytes that clear all 24 columns. Wait at least 1 ms after power-on
 * before constructing it.
 *
 * @param connection plain I2C connection bound to 0x3E or 0x3F
 */
open class PCF8566Minimal(protected val connection: Connection) {

    companion object {
        /** 7-bit I2C address with SA0 = VSS. */
        const val I2C_ADDRESS = 0x3E
        /** 7-bit I2C address with SA0 = VDD. */
        const val I2C_ADDRESS_SA0_HIGH = 0x3F

        /** Display RAM columns (segment outputs S0–S23). */
        const val COLUMNS = 24

        /** 7-segment bytes for digits 0–9 in the default 1:4 wiring (bits a c b DP f e g d). */
        @JvmField
        val SEVEN_SEG = intArrayOf(0xED, 0x60, 0xA7, 0xE3, 0x6A, 0xCB, 0xCF, 0xE0, 0xEF, 0xEB)
        /** Decimal point bit; OR it into a [SEVEN_SEG] byte. */
        const val SEG_DP = 0x10
        /** Blank digit. */
        const val SEG_BLANK = 0x00

        internal const val CMD_MODE_SET = 0x40
        internal const val CMD_LOAD_PTR = 0x00
        internal const val CMD_DEVICE_SELECT = 0x60
        internal const val CMD_BLINK = 0x70
        internal const val CMD_BANK_SELECT = 0x78
        internal const val CONTINUE = 0x80
        internal const val MODE_LP = 0x10
        internal const val MODE_E = 0x08
        internal const val MODE_B = 0x04

        /** M1:M0 per number of backplanes (index 1–4). */
        internal val MODE_CODES = intArrayOf(0, 0x01, 0x02, 0x03, 0x00)
        /** Display RAM columns covered by one data byte per number of backplanes (index 1–4). */
        internal val COLUMNS_PER_BYTE = intArrayOf(0, 8, 4, 3, 2)
    }

    /** Current number of backplanes (drive mode). */
    protected var backplanes = 4

    init {
        val buf = ByteArray(2 + 12)
        buf[0] = (CONTINUE or CMD_MODE_SET or MODE_E or MODE_CODES[4]).toByte()
        buf[1] = CMD_LOAD_PTR.toByte()
        connection.write(buf)
    }

    protected fun writeCmd(cmd: Int) {
        connection.write(byteArrayOf(cmd.toByte()))
    }

    /**
     * Zeroes the display RAM (all segments off) with enough zero bytes to cover all 24 columns
     * in the current drive mode.
     */
    fun clear() {
        val cpb = COLUMNS_PER_BYTE[backplanes]
        connection.write(ByteArray(1 + (COLUMNS + cpb - 1) / cpb))
    }

    /**
     * Loads the data pointer and writes raw display data bytes. One byte covers 2 columns in
     * 1:4 mode (8 / 4 / 3 in static / 1:2 / 1:3 mode). An empty [data] sends nothing.
     *
     * @param address RAM column address, 0–23
     * @param data display data bytes
     * @throws IllegalArgumentException if [address] is outside 0–23
     */
    fun writeRaw(address: Int, data: ByteArray) {
        require(address in 0 until COLUMNS) { "address must be 0..23" }
        if (data.isEmpty()) return
        val buf = ByteArray(1 + data.size)
        buf[0] = (CMD_LOAD_PTR or address).toByte()
        data.copyInto(buf, 1)
        connection.write(buf)
    }

    /**
     * Writes one 7-segment byte at RAM column `position * 2` (1:4 mode).
     *
     * @param position digit position, 0–11
     * @param segments segment byte (bits a c b DP f e g d); see [SEVEN_SEG] and [SEG_DP]
     * @throws IllegalArgumentException if [position] is outside 0–11
     */
    fun setDigit7seg(position: Int, segments: Int) {
        require(position in 0 until COLUMNS / 2) { "position must be 0..11" }
        writeRaw(position * 2, byteArrayOf(segments.toByte()))
    }
}
