'use strict';

const {
    UC8176Minimal, UC8176Full, BLACK, WHITE, RED, MODE_KWR, MODE_KW, MAX_WIDTH, MAX_HEIGHT,
} = require('./uc8176');

/**
 * IL0398 black/white e-paper controller — minimal interface.
 *
 * Drives a 400 x 300 (up to 400 source x 300 gate) black/white
 * electrophoretic panel (candidate module: Waveshare 4.2inch e-Paper V1,
 * unverified). The IL0398 is the same silicon as the UC8176; the datasheet is
 * titled IL0389. The driver keeps the picture in a framebuffer and sends it on
 * show(). Every update is the datasheet sequence DTM1 + DTM2 -> PON -> DRF ->
 * POF, waiting on BUSY_N after each power/refresh step; show() resolves only
 * when the whole refresh is done (no stated duration; not yet measured on a
 * 400 x 300 panel).
 *
 * The connection is a DisplayConnection (see specs/transport_display.md) that
 * owns CS#, D/C#, RES# and BUSY_N. BUSY_N is active low.
 *
 * The constructor starts the initialisation sequence; every method waits for
 * it, and `ready()` resolves (or rejects, e.g. on a BUSY_N timeout) when it is
 * done.
 *
 * Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 = white,
 * bit 0 = black. The controller drives a pixel only when its NEW and OLD bits
 * differ, so the driver sends OLD = NOT NEW: every pixel is driven to its final
 * state and a refresh does not depend on the previous picture. PSR and CDI are
 * written explicitly at initialisation instead of relying on the OTP defaults.
 *
 * @param {object} connection - A DisplayConnection (SIMPLEX wiring is enough).
 * @param {object} [options]
 * @param {number} [options.width=400] - Pixels per row, a multiple of 8, 8..400.
 * @param {number} [options.height=300] - Rows, 1..300.
 * @param {number|null} [options.busyTimeoutMs=30000] - Limit for every BUSY_N wait in
 *   milliseconds, or null for no limit. The default of 30 s is a driver choice, not a datasheet value.
 * @throws {RangeError} If width or height is out of range.
 */
class IL0398Minimal extends UC8176Minimal {
    static get NAME() { return 'IL0398'; }
}

/**
 * IL0398 black/white e-paper controller — full interface.
 *
 * Extends IL0398Minimal with drawing helpers, partial-window updates, pixel
 * mode / scan direction, power and VCOM settings, frame rate, user LUTs and
 * the read commands (status, temperature, revision, VCOM, low power, OTP).
 *
 * Register layouts follow the IL0389 datasheet; see specs/display/il0398.md. The read*
 * methods need a half-duplex wire mode (the controller drives the shared
 * DIN/DOUT line); with a SIMPLEX connection they reject.
 */
class IL0398Full extends UC8176Full {
    static get NAME() { return 'IL0398'; }
}

module.exports = {
    IL0398Minimal, IL0398Full,
    BLACK, WHITE, RED, MODE_KWR, MODE_KW, MAX_WIDTH, MAX_HEIGHT,
};
