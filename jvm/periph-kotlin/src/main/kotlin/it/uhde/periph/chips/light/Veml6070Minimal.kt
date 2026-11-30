package it.uhde.periph.chips.light

import it.uhde.periph.connection.Connection

/**
 * VEML6070 — UVA light sensor (Vishay), minimal driver.
 *
 * The chip has no register pointer: one 8-bit command byte is written to address 0x38, and the
 * 16-bit UV value is read as two single bytes, the MSB from address 0x39 and the LSB from address
 * 0x38. The driver therefore takes two plain [Connection]s on the same bus.
 *
 * ## Configuration defaults
 * - Nothing is written at construction; [init] writes the command 0x06
 * - Integration time 1T, shutdown off, ACK output off
 * - [readUva] does not block: wait at least the refresh time (125 ms at 1T with RSET = 300 kΩ)
 *   between samples
 *
 * @param connection I²C connection bound to 0x38 (command write and LSB read)
 * @param connectionMsb I²C connection bound to 0x39 (MSB read only)
 */
open class Veml6070Minimal(
    protected val connection: Connection,
    protected val connectionMsb: Connection,
) {
    companion object {
        /** Address of the command register and the LSB read. */
        const val ADDRESS = 0x38
        /** Address of the MSB read (never written). */
        const val ADDRESS_MSB = 0x39
        /** SMBus Alert Response Address. */
        const val ADDRESS_ARA = 0x18

        const val CMD_DEFAULT = 0x06
        const val CMD_RESERVED = 0x02
        const val BIT_SD = 0x01
        const val BIT_ACK_THD = 0x10
        const val BIT_ACK = 0x20
        const val IT_SHIFT = 2
        const val IT_MASK = 0x0C
    }

    protected var commandByte = CMD_DEFAULT

    protected fun writeCommand(cmd: Int) {
        val c = (cmd and 0x3D) or CMD_RESERVED // bits 7:6 = 0, bit 1 = 1
        connection.write(byteArrayOf(c.toByte()))
        commandByte = c
    }

    /** Write the default command 0x06 (1T, running, ACK off) to address 0x38. */
    open fun init() {
        writeCommand(CMD_DEFAULT)
    }

    /** Read the 16-bit UVA value in steps (MSB from 0x39, then LSB from 0x38). */
    fun readUva(): Int {
        val msb = connectionMsb.read(1)[0].toInt() and 0xFF
        val lsb = connection.read(1)[0].toInt() and 0xFF
        return (msb shl 8) or lsb
    }
}
