package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.DisplayConn
import java.io.IOException

/**
 * IL0398 black/white e-paper controller — full driver.
 *
 * <p>Extends {@link Il0398Minimal} with drawing helpers, partial-window
 * updates, pixel mode / scan direction, power and VCOM
 * settings, frame rate, user LUTs and the read commands (status, temperature,
 * revision, VCOM, low power, OTP).
 *
 * <p>Register layouts follow the IL0389 datasheet; see
 * {@code specs/display/il0398.md}. The {@code read*} methods need a half-duplex wire mode; with a SIMPLEX
 * connection they throw {@link UnsupportedOperationException}.
 */
@CompileStatic
class Il0398Full extends Uc8176Full {

    /**
     * Construct a 400 x 300 driver with a 30 s BUSY_N timeout.
     *
     * @param connection display connection
     */
    Il0398Full(DisplayConn connection) {
        super(connection)
    }

    /**
     * Construct the driver; see {@link Il0398Minimal}.
     *
     * @param connection    display connection
     * @param width         pixels per row, a multiple of 8, 8..400
     * @param height        rows, 1..300
     * @param busyTimeoutMs limit for every BUSY_N wait, {@code <= 0} for no limit
     */
    Il0398Full(DisplayConn connection, int width, int height, long busyTimeoutMs) {
        super(connection, width, height, busyTimeoutMs)
    }

    @Override
    protected String chipName() {
        return "IL0398"
    }
}
