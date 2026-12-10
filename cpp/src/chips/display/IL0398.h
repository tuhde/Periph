#pragma once
#include "UC8176.h"

// The IL0398 is the same silicon as the UC8176 (the datasheet is titled IL0389), so its drivers are the UC8176
// drivers under the IL0398 names.

/**
 * @brief IL0398 black/white e-paper controller — minimal interface.
 *
 * Drives a 400 x 300 (up to 400 source x 300 gate) black/white
 * electrophoretic panel (candidate module: Waveshare 4.2inch e-Paper V1,
 * unverified). The IL0398 is the same silicon as the UC8176; the datasheet is
 * titled IL0389. The driver keeps the picture in a caller-supplied
 * framebuffer and sends it on show(). Every update is the datasheet sequence
 * `DTM1 + DTM2 -> PON -> DRF -> POF`, waiting on BUSY_N after each
 * power/refresh step; show() blocks for the whole refresh (no stated
 * duration; not yet measured on a 400 x 300 panel).
 *
 * The connection is a display connection (`DisplayConnectionBase` family, see
 * `specs/transport_display.md`) that owns CS#, D/C#, RES# and BUSY_N. The
 * driver is generic over its class (`CONN`): it needs `reset()`,
 * `waitBusy(busyActiveHigh, timeoutMs)`, `sendCommand(cmd, data, len)`,
 * `sendData(data, len)` and, for the Full read methods, `readData(buf, len)`.
 * BUSY_N is active low, so the driver passes `busyActiveHigh = false`.
 *
 * No heap allocation and no exceptions: the framebuffer is an array you
 * provide (`width / 8 * height` bytes, 15 000 bytes at 400 x 300), and
 * failures are reported through `valid()` and bool return values.
 *
 * Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 = white,
 * bit 0 = black. The controller drives a pixel only when its NEW and OLD bits
 * differ, so the driver sends OLD = NOT NEW: every pixel is driven to its
 * final state and a refresh does not depend on the previous picture. PSR and
 * CDI are written explicitly at initialisation instead of relying on the OTP
 * defaults.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class IL0398Minimal : public UC8176Minimal<CONN> {
public:
    using UC8176Minimal<CONN>::UC8176Minimal;
};

/**
 * @brief IL0398 black/white e-paper controller — full interface.
 *
 * Extends IL0398Minimal with drawing helpers, partial-window updates, pixel
 * mode / scan direction, power and VCOM settings, frame rate, user LUTs and
 * the read commands (status, temperature, revision, VCOM, low power, OTP).
 *
 * Register layouts follow the IL0389 datasheet; see
 * `specs/display/il0398.md`. The `read_*` methods need a half-duplex connection wire mode (the controller
 * drives the shared DIN/DOUT line); with a simplex connection they return
 * false.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class IL0398Full : public UC8176Full<CONN> {
public:
    using UC8176Full<CONN>::UC8176Full;
};
