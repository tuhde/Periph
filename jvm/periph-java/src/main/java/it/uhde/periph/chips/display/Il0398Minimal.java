package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;

/**
 * IL0398 black/white e-paper controller — minimal driver.
 *
 * <p>Drives a 400 x 300 (up to 400 source x 300 gate) black/white
 * electrophoretic panel (candidate module: Waveshare 4.2inch e-Paper V1,
 * unverified; the datasheet is titled IL0389). The driver keeps the picture
 * in a framebuffer and sends it on {@link #show()}. Every update is the
 * datasheet sequence {@code DTM1 + DTM2 -> PON -> DRF -> POF}, waiting on
 * BUSY_N (active low) after each power/refresh step; {@code show()} blocks for
 * the whole refresh (no stated duration; not yet measured on a 400 x 300
 * panel).
 *
 * <p>The connection is a {@link DisplayConn}, which owns CS#, D/C#, RES# and
 * BUSY_N (see {@code specs/transport_display.md}); SIMPLEX wiring is enough.
 *
 * <p>Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 =
 * white, bit 0 = black. The controller drives a pixel only when its NEW and
 * OLD bits differ, so the driver sends OLD = NOT NEW and every pixel is driven
 * to its final state. PSR and CDI are written explicitly at initialisation.
 */
public class Il0398Minimal extends Uc8176Minimal {

    /**
     * Construct a 400 x 300 driver with a 30 s BUSY_N timeout and run the
     * initialisation sequence.
     *
     * @param connection display connection
     * @throws IOException if the bus fails or BUSY_N never goes high
     */
    public Il0398Minimal(DisplayConn connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver and run the initialisation sequence: hardware
     * reset, wait for BUSY_N, PSR {@code 0x1F} (B/W, LUT from OTP, scan up,
     * shift right, booster on), TRES, and CDI
     * {@code 0x97} (VBD = 10, DDX = 01). The panel picture is left unchanged until {@link #show()}.
     *
     * @param connection     display connection
     * @param width          pixels per row, a multiple of 8, 8..400
     * @param height         rows, 1..300
     * @param busyTimeoutMs  limit for every BUSY_N wait in milliseconds,
     *                       {@code <= 0} for no limit (30 s is a good
     *                       default; the refresh has no stated duration)
     * @throws IllegalArgumentException if width or height is out of range
     * @throws IOException if the bus fails or BUSY_N never goes high
     */
    public Il0398Minimal(DisplayConn connection, int width, int height, long busyTimeoutMs)
            throws IOException {
        super(connection, width, height, busyTimeoutMs);
    }

    @Override protected String chipName() {
        return "IL0398";
    }
}
