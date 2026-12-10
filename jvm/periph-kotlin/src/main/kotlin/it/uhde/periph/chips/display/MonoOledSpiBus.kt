package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/** 4-wire SPI transport on a display connection: D/C low for every command byte, high for RAM data. */
class MonoOledSpiBus(private val conn: DisplayConn, private val chunk: Int = CHUNK) : MonoOledBus {

    companion object {
        /** Largest data write in bytes (one page). */
        const val CHUNK = 128
    }

    override fun writeCommands(bytes: ByteArray) {
        for (b in bytes) conn.sendCommand(b.toInt() and 0xFF, ByteArray(0))
    }

    override fun writeData(buf: ByteArray, off: Int, len: Int) {
        var i = 0
        while (i < len) {
            val n = minOf(chunk, len - i)
            conn.sendData(buf.copyOfRange(off + i, off + i + n))
            i += n
        }
    }

    override fun hardwareReset() {
        conn.reset()
    }
}
