#pragma once
// Shared body of the PCD8544 hardware-in-loop tests (one app per platform).
//
// The controller has no data output: the checks cover argument handling and that every
// command sequence is accepted without the driver going invalid. The picture itself is
// verified by eye (see the demo example).
#include <stdint.h>

/** @brief Run the PCD8544 checks on a PCD8544Full instance.
 *  @param chip   Driver instance, already constructed.
 *  @param report Callable (const char* label, bool ok).
 */
template <typename CHIP, typename REPORT>
void pcd8544Checks(CHIP& chip, REPORT report) {
    report("init_valid", chip.valid());
    chip.draw_rect(0, 0, 84, 48);
    report("framebuffer_readback", chip.get_pixel(0, 0) && !chip.get_pixel(5, 5));
    report("contrast_range_rejected", !chip.set_contrast(91));
    report("bias_range_rejected", !chip.set_bias(8));

    chip.show();
    chip.draw_line(0, 0, 83, 47);
    chip.show_page(0);
    report("set_contrast", chip.set_contrast(70) && chip.set_contrast(60));
    report("set_bias", chip.set_bias(4) && chip.set_bias(3));
    report("set_temp_coefficient", chip.set_temp_coefficient(2) && chip.set_temp_coefficient(0));
    chip.set_invert(true);
    chip.set_invert(false);
    chip.set_all_on(true);
    chip.set_all_on(false);
    chip.set_display(false);
    chip.set_display(true);
    chip.sleep();
    chip.wake();
    chip.refresh();
    report("valid_after_commands", chip.valid());
}
