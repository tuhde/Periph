// UC1701 complete example: 102 x 64 monochrome LCD module (EA DOGS102), Raspberry Pi (Linux GCC)
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCK=GPIO11, CS0=GPIO8 (CE0), CD=GPIO25, RST=GPIO17.
// Complete: every Full method - drawing, icons, contrast, modes, flip, scroll, power.
#include <cstdio>
#include <cstdlib>
#include "DisplayConnectionLinux.h"
#include "OutputPinLinux.h"
#include "InputPinLinux.h"
#include "UC1701.h"

#include <time.h>
#include <unistd.h>
#define PRINT std::printf
#define DELAY_MS(ms) usleep((ms) * 1000u)

static inline uint32_t NOW_MS() {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return static_cast<uint32_t>(t.tv_sec * 1000u + t.tv_nsec / 1000000u);
}

static void run(UC1701Full<DisplayConnectionLinux>& lcd) {
    // Framebuffer drawing: everything is composed in RAM and sent with show().
    lcd.clear();                                            // Clear framebuffer, () → void
                                                            // the panel is unchanged until show()
    lcd.fill(true);                                         // Fill framebuffer, (on=true) → void
                                                            // sets (or clears) every pixel
    lcd.fill(false);                                        // Fill framebuffer, (on=true) → void
    lcd.draw_rect(0, 0, 102, 64);                           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    lcd.draw_line(0, 0, 101, 63);                           // Draw line, (x0, y0, x1, y1, on=true) → void
                                                            // Bresenham line into the framebuffer
    lcd.draw_rect(10, 10, 30, 20, true, true);              // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
                                                            // filled rectangle
    lcd.set_pixel(51, 32, true);                            // Set pixel, (x, y, on=true) → void
    bool lit = lcd.get_pixel(51, 32);                       // Read framebuffer pixel, (x, y) → bool
                                                            // reads the framebuffer, not the panel
    static const uint8_t icon[8] = {0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42};
    lcd.blit(80, 16, icon, sizeof(icon));                   // Copy bitmap, (x, y multiple of 8, columns, len, height_pages=1) → bool
    lcd.show();                                             // Send framebuffer to the display, () → void
    DELAY_MS(2000);
    lcd.show_page(2);                                       // Send one framebuffer page, (page 0..7) → void
                                                            // cheaper partial update of 8 rows
    static const uint8_t icons[102] = {0};
    lcd.write_icons(icons, sizeof(icons));                  // Write the icon line, (columns, len=width) → bool
                                                            // RAM page 8; modules without an icon line show nothing

    // Contrast: the ratio is the coarse control, the electronic volume the fine one.
    lcd.set_contrast(24);                                   // Set electronic volume, (value 0..63) → bool
                                                            // at ratios 5..7 limited to 62, 48 and 37 (VLCD below 11.5 V)
    lcd.set_resistor_ratio(6);                              // Set regulator resistor ratio, (ratio code 0..7) → bool
    lcd.set_bias(7);                                        // Set LCD bias, (7 or 9) → bool
                                                            // 1/7 bias, used by some modules
    DELAY_MS(1000);
    lcd.set_bias(9);                                        // Set LCD bias, (7 or 9) → bool
    lcd.set_resistor_ratio(7);                              // Set regulator resistor ratio, (ratio code 0..7) → bool
    lcd.set_contrast(16);                                   // Set electronic volume, (value 0..63) → bool
    lcd.set_temp_compensation(-0.05f);                      // Set temperature compensation, (-0.05 or -0.11 %/°C) → bool
                                                            // UC1701 only
    lcd.set_temp_compensation(-0.11f);                      // Set temperature compensation, (-0.05 or -0.11 %/°C) → bool
    lcd.set_power(true, true, true);                        // Power control, (booster, regulator, follower) → void

    // Display modes and orientation.
    lcd.set_invert(true);                                   // Invert display, (on) → void
                                                            // RAM is unchanged
    DELAY_MS(1000);
    lcd.set_invert(false);                                  // Invert display, (on) → void
    lcd.set_all_on(true);                                   // Force all pixels on, (on) → void
                                                            // RAM is kept
    DELAY_MS(1000);
    lcd.set_all_on(false);                                  // Force all pixels on, (on) → void
    lcd.set_flip(true, true);                               // Mirror display, (horizontal, vertical) → void
                                                            // relative to the constructor orientation; rewrites the picture
    DELAY_MS(1500);
    lcd.set_flip(false, false);                             // Mirror display, (horizontal, vertical) → void
    for (uint8_t line = 0; line < 64; line += 2) {
        lcd.set_start_line(line);                           // Scroll the image up, (line 0..63) → void
        DELAY_MS(50);
    }
    lcd.set_start_line(0);                                  // Scroll the image up, (line 0..63) → void

    // Power, maintenance and raw commands.
    lcd.set_display(false);                                 // Display on/off, (on) → void
                                                            // RAM and settings are kept
    DELAY_MS(1000);
    lcd.set_display(true);                                  // Display on/off, (on) → void
    lcd.sleep();                                            // Enter power save, () → void
                                                            // display off, all pixels on
    DELAY_MS(1000);
    lcd.wake();                                             // Leave power save, () → void
    lcd.refresh();                                          // Refresh the controller, () → void
                                                            // software reset, every cached setting again, then the picture
    const uint8_t nop = 0xE3;
    lcd.send_command(&nop, 1);                              // Send raw command stream, (bytes, len) → void
    // lcd.set_n_line(13);       // N-line inversion, (lines 0..32) → bool — NT7534Full only, in place of set_temp_compensation
    // uint8_t reset = 0xE2; lcd.send_command(&reset, 1);  // before cutting power: discharges the LCD capacitors
    PRINT("pixel read back: %d\n", lit ? 1 : 0);
}

int main() {
    const char* chip_path = getenv("GPIO_CHIP");
    if (!chip_path) chip_path = "/dev/gpiochip0";

    OutputPinLinux dc(chip_path, 25);                   // Create D/C# pin, (chip_path, offset=25)
    OutputPinLinux res(chip_path, 17, true);            // Create RES# pin, (chip_path, offset=17, initial_high=false)
    DisplayConnectionLinux connection(0, 0, &dc, &res, nullptr, DisplayWireMode::kSimplex, 4000000);  // Create display connection, (bus=0, device=0, dc, res, busy, wireMode=kSimplex, max_speed_hz=4000000)
    UC1701Full<DisplayConnectionLinux> lcd(connection);  // Create UC1701 driver, (connection, width=102, height=64, column_offset=30, bias=9, resistor_ratio=7, contrast=16, ...)
    if (!lcd.valid()) {
        PRINT("UC1701 init failed (check wiring)\n");
        return 1;
    }
    run(lcd);
    return 0;
}
