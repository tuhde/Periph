#pragma once
// Shared body of the IL3820 hardware-in-loop tests (one app per platform).
//
// Needs an IL3820 panel on the connection: show() waits for the real refresh
// (several seconds) and fails when BUSY never goes low.
#include <stdint.h>

/** @brief Run the IL3820 checks on an IL3820Full instance.
 *  @param chip   Driver instance, already constructed.
 *  @param report Callable (const char* label, bool ok).
 */
template <typename CHIP, typename REPORT>
void il3820Checks(CHIP& chip, REPORT report) {
    report("init_valid", chip.valid());

    chip.clear();
    chip.set_pixel(1, 1, CHIP::BLACK);
    report("pixel_black_readback", chip.get_pixel(1, 1) == CHIP::BLACK);
    chip.set_pixel(3, 1, CHIP::WHITE);
    report("pixel_white_readback", chip.get_pixel(3, 1) == CHIP::WHITE);
    chip.draw_rect(0, 0, chip.width(), chip.height(), CHIP::BLACK);
    chip.draw_line(0, 0, chip.width() - 1, chip.height() - 1, CHIP::BLACK);
    report("drawing_accepted", chip.get_pixel(0, 0) == CHIP::BLACK);

    report("show_returns_true", chip.show());
    report("show_region_returns_true", chip.show_region(8, 8, 32, 32));
    report("sleep_accepted", chip.sleep());
    report("wake_returns_true", chip.wake());
    report("sleep_again", chip.sleep());
}
