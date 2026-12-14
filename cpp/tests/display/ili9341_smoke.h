#pragma once
// Shared body of the ILI9341 hardware-in-loop tests (one app per platform).
//
// The controller is used write-only (no BUSY, no read-back by default): the checks cover
// the geometry and argument handling and that every command sequence is accepted without
// the driver going invalid. The picture itself is verified by eye (see the demo example).
#include <stdint.h>

/** @brief Run the ILI9341 checks on an ILI9341Full instance.
 *  @param chip   Driver instance, already constructed.
 *  @param report Callable (const char* label, bool ok).
 */
template <typename CHIP, typename REPORT>
void ili9341Checks(CHIP& chip, REPORT report) {
    report("init_valid", chip.valid());
    report("geometry_240x320", chip.width() == 240 && chip.height() == 320);
    chip.set_rotation(1);
    report("rotation_swaps_size", chip.width() == 320 && chip.height() == 240);
    chip.set_rotation(0);
    report("color565", CHIP::color565(255, 0, 0) == CHIP::RED);
    report("window_outside_rejected", !chip.begin_pixels(0, 0, 241, 1));

    static const uint8_t pixels[32] = {0};
    chip.fill(CHIP::BLUE);
    chip.fill_rect(10, 10, 40, 30, CHIP::RED);
    chip.draw_line(0, 0, 239, 319, CHIP::WHITE);
    chip.draw_rect(20, 60, 50, 40, CHIP::GREEN);
    report("blit_accepted", chip.blit(5, 5, 4, 4, pixels, sizeof(pixels)));
    report("blit_short_rejected", !chip.blit(5, 5, 4, 4, pixels, 30));
    report("begin_pixels", chip.begin_pixels(100, 100, 4, 4));
    chip.write_pixels(pixels, sizeof(pixels));
    chip.end_pixels();
    chip.set_scroll_area(0, 0);
    chip.scroll(10);
    chip.scroll_off();
    chip.set_partial_area(0, 99);
    chip.partial_off();
    chip.set_idle(true);
    chip.set_idle(false);
    chip.set_gamma_curve(1);
    chip.set_brightness(255);
    chip.set_frame_rate(24);
    chip.sleep();
    chip.wake();
    chip.display_off();
    chip.display_on();
    report("valid_after_commands", chip.valid());
}
