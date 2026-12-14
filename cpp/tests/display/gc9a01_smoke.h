#pragma once
// Shared body of the GC9A01 hardware-in-loop tests (one app per platform).
//
// The controller is used write-only (no BUSY, no read-back by default): the checks cover
// the geometry and argument handling and that every command sequence is accepted without
// the driver going invalid. The picture itself is verified by eye (see the demo example).
#include <stdint.h>

/** @brief Run the GC9A01 checks on a GC9A01Full instance.
 *  @param chip   Driver instance, already constructed.
 *  @param report Callable (const char* label, bool ok).
 */
template <typename CHIP, typename REPORT>
void gc9a01Checks(CHIP& chip, REPORT report) {
    report("init_valid", chip.valid());
    report("geometry_240x240", chip.width() == 240 && chip.height() == 240);
    chip.set_rotation(1);
    report("rotation_keeps_size", chip.width() == 240 && chip.height() == 240);
    chip.set_rotation(0);
    report("color565", CHIP::color565(255, 0, 0) == CHIP::RED);
    report("window_outside_rejected", !chip.begin_pixels(0, 0, 241, 1));

    static const uint8_t pixels[32] = {0};
    chip.fill(CHIP::BLUE);
    chip.fill_rect(10, 10, 40, 30, CHIP::RED);
    chip.draw_line(0, 0, 239, 239, CHIP::WHITE);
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
    chip.set_dot_inversion(4);
    chip.set_brightness(255);
    chip.set_power_control(19, 19, 34);
    chip.sleep();
    chip.wake();
    chip.display_off();
    chip.display_on();
    report("valid_after_commands", chip.valid());
}
