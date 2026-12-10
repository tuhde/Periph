package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * IL0398 black/white e-paper controller — minimal driver.
 *
 * Drives a 400 x 300 (up to 400 source x 300 gate) black/white electrophoretic
 * panel (candidate module: Waveshare 4.2inch e-Paper V1, unverified; the
 * datasheet is titled IL0389). The driver keeps the picture in a framebuffer
 * and sends it on [show]. Every update is the datasheet sequence
 * `DTM1 + DTM2 -> PON -> DRF -> POF`, waiting on BUSY_N (active low) after each
 * power/refresh step; [show] blocks for the whole refresh (no stated duration;
 * not yet measured on a 400 x 300 panel).
 *
 * The connection is a [DisplayConn], which owns CS#, D/C#, RES# and BUSY_N (see
 * `specs/transport_display.md`); SIMPLEX wiring is enough.
 *
 * Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 = white,
 * bit 0 = black. The controller drives a pixel only when its NEW and OLD bits
 * differ, so the driver sends OLD = NOT NEW and every pixel is driven to its
 * final state.
 *
 * The constructor runs the initialisation sequence: hardware reset, wait for
 * BUSY_N, PSR 0x1F (B/W, LUT from OTP, scan up, shift right, booster on), TRES
 * and CDI 0x97 (VBD = 10, DDX = 01). The panel picture is left unchanged until
 * [show].
 *
 * @param connection display connection
 * @param width pixels per row, a multiple of 8, 8..400
 * @param height rows, 1..300
 * @param busyTimeoutMs limit for every BUSY_N wait in milliseconds, `<= 0` for
 *   no limit (30 s is a good default; the refresh has no stated duration)
 * @throws IllegalArgumentException if width or height is out of range
 * @throws IOException if the bus fails or BUSY_N never goes high
 */
open class Il0398Minimal @JvmOverloads constructor(
    connection: DisplayConn,
    width: Int = MAX_WIDTH,
    height: Int = MAX_HEIGHT,
    busyTimeoutMs: Long = 30_000L,
) : Uc8176Minimal(connection, width, height, busyTimeoutMs) {

    companion object {
        const val BLACK = Uc8176Minimal.BLACK
        const val WHITE = Uc8176Minimal.WHITE
        const val RED = Uc8176Minimal.RED
        const val MODE_KW = Uc8176Minimal.MODE_KW
        const val MODE_KWR = Uc8176Minimal.MODE_KWR
        const val MAX_WIDTH = Uc8176Minimal.MAX_WIDTH
        const val MAX_HEIGHT = Uc8176Minimal.MAX_HEIGHT
    }

    override val chipName: String get() = "IL0398"
}
