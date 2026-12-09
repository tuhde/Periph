#pragma once
// Shared body of the IL0376F hardware-in-loop tests (one app per platform).
//
// Needs an IL0376F panel on the connection: show() waits for the real refresh
// (tens of seconds at 200 x 300) and fails when BUSY_N never reports ready.
#include <stdint.h>

/** @brief Run the IL0376F checks on a IL0376FFull instance.
 *  @param chip   Driver instance, already constructed.
 *  @param report Callable (const char* label, bool ok).
 */
template <typename CHIP, typename REPORT>
void il0376fChecks(CHIP& chip, REPORT report) {
    report("init_valid", chip.valid());

    chip.clear();
    chip.set_pixel(1, 1, CHIP::BLACK);
    report("pixel_black_readback", chip.get_pixel(1, 1) == CHIP::BLACK);
    chip.set_pixel(3, 1, CHIP::GRAY1);
    report("pixel_gray_readback", chip.get_pixel(3, 1) == CHIP::GRAY1);
    chip.draw_rect(0, 0, chip.width(), chip.height(), CHIP::BLACK);
    chip.draw_line(0, 0, chip.width() - 1, chip.height() - 1, CHIP::BLACK);
    report("drawing_accepted", chip.get_pixel(0, 0) == CHIP::BLACK);

    report("show_returns_true", chip.show());
    report("valid_after_show", chip.valid());
    report("sleep_accepted", chip.sleep());
}
