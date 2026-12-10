package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.DisplayConn
import java.io.IOException

/**
 * SSD1680 black/white/red e-paper controller — full driver.
 *
 * <p>Extends {@link SSD1680Minimal} with drawing helpers, RAM-window updates,
 * update mode, mirroring and gate scan order, gate/source/VCOM voltages, border,
 * soft start, temperature sensor, a user waveform and a raw command.
 */
class SSD1680Full extends SSD1681Full {

    protected static final int CMD_UPDATE_CTRL1 = 0x21

    /**
     * Construct a 176 x 296 driver with a 30 s BUSY timeout.
     *
     * @param connection display connection
     * @throws IOException if the bus fails or BUSY never goes low
     */
    SSD1680Full(DisplayConn connection) throws IOException {
        super(connection, 176, 296, 30_000L, 176, 296)
    }

    /**
     * Construct the driver; see {@link SSD1680Minimal#SSD1680Minimal(DisplayConn, int, int, long)}.
     *
     * @param connection    display connection
     * @param width         pixels per row, a multiple of 8, 8..176
     * @param height        rows, 1..296
     * @param busyTimeoutMs limit for every BUSY wait, {@code <= 0} for no limit
     * @throws IOException if the bus fails or BUSY never goes low
     */
    SSD1680Full(DisplayConn connection, int width, int height, long busyTimeoutMs)
            throws IOException {
        super(connection, width, height, busyTimeoutMs, 176, 296)
    }

    @Override
    protected String chipName() {
        return "SSD1680"
    }

    /**
     * Select the source output range.
     *
     * @param narrow {@code false} for S0..S175, {@code true} for S8..S167
     * @throws IOException on a bus error
     */
    void setSourceOutputMode(boolean narrow) throws IOException {
        commandOf(CMD_UPDATE_CTRL1, 0x00, narrow ? 0x80 : 0x00)
    }
}
