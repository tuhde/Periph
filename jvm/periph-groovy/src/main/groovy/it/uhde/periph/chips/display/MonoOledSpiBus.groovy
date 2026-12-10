package it.uhde.periph.chips.display

import groovy.transform.CompileStatic

import it.uhde.periph.connection.DisplayConn

import java.io.IOException

/** 4-wire SPI transport on a display connection: D/C low for every command byte, high for RAM data. */
@CompileStatic
final class MonoOledSpiBus implements MonoOledBus {

    /** Largest data write in bytes (one page). */
    static final int CHUNK = 128

    private final DisplayConn conn
    private final int chunk

    /**
     * Create the transport.
     *
     * @param connection display connection (D/C required, RES optional, no BUSY)
     */
    MonoOledSpiBus(DisplayConn connection) {
        this(connection, CHUNK)
    }

    /** Create the transport with a different data chunk size (one page of the chip). */
    MonoOledSpiBus(DisplayConn connection, int chunk) {
        this.conn = connection
        this.chunk = chunk
    }

    @Override public void writeCommands(byte[] bytes) throws IOException {
        for (byte b : bytes) conn.sendCommand(b & 0xFF, new byte[0])
    }

    @Override public void writeData(byte[] buf, int off, int len) throws IOException {
        for (int i = 0; i < len; i += chunk) {
            int n = Math.min(chunk, len - i)
            byte[] chunk = new byte[n]
            System.arraycopy(buf, off + i, chunk, 0, n)
            conn.sendData(chunk)
        }
    }

    @Override public void hardwareReset() throws IOException {
        conn.reset()
    }
}
