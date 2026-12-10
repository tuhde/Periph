// SSD1309 complete example: SSD1309 128 x 64 OLED, Arduino (3.3 V board)
// Wiring: SDA/SCL = the board's Wire pins (ESP32: TEST_SDA 8 / TEST_SCL 9); VDD = 3V3
// Module: 0.96" 128 x 64 OLED (SSD1309), I2C address 0x3C (SA0 = low) or 0x3D (SA0 = high); pull-ups 4.7 k to 3.3 V.
// Complete: every Full method - drawing, contrast, invert, flip, scroll, drive tuning, reads, sleep.
#include <stdarg.h>
#include <stdio.h>
#include <Wire.h>
#include <Periph.h>

#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x3C
#endif

static void PRINT(const char* fmt, ...) {
    char buf[96];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    Serial.print(buf);
}
#define DELAY_MS(ms) delay(ms)

static void run(SSD1309Full& lcd) {
    // Framebuffer drawing: everything is composed in RAM and sent with show().
    lcd.clear();                                    // Clear framebuffer, ()
                                                    // zeroes every pixel of the framebuffer; the panel is unchanged until show()
    lcd.fill(true);                                 // Fill framebuffer, (on=true)
                                                    // sets (or clears) every pixel
    lcd.fill(false);                                // Fill framebuffer, (on=true)
    lcd.draw_rect(0, 0, 128, 64);                   // Draw rectangle, (x, y, w, h, on=true, fill=false)
                                                    // one-pixel outline around the whole panel
    lcd.draw_line(0, 0, 127, 63);                   // Draw line, (x0, y0, x1, y1, on=true)
                                                    // Bresenham line into the framebuffer
    lcd.draw_line(0, 63, 127, 0);                   // Draw line, (x0, y0, x1, y1, on=true)
    lcd.draw_rect(10, 10, 30, 20, true, true);      // Draw rectangle, (x, y, w, h, on=true, fill=false)
                                                    // filled rectangle
    lcd.draw_rect(18, 16, 14, 8, false, true);      // Draw rectangle, (x, y, w, h, on=true, fill=false)
                                                    // on=false clears pixels: a hole in the filled rectangle
    lcd.set_pixel(64, 32, true);                    // Set pixel, (x, y, on=true)
    bool lit = lcd.get_pixel(64, 32);               // Read framebuffer pixel, (x, y) → bool
                                                    // reads the framebuffer, not the panel
    (void)lit;
    static const uint8_t icon[16] = {0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42, 0x3C, 0x00, 0x7E, 0x81, 0x81, 0x81, 0x7E, 0x00};
    lcd.blit(100, 16, icon, sizeof(icon), 2);       // Copy bitmap, (x, y multiple of 8, columns, len, height_pages=1)
                                                    // two page rows of 8 columns, bit 0 = top pixel
    lcd.show();                                     // Send framebuffer to the display, ()
                                                    // per page: page + column command, then 128 data bytes in 31-byte chunks
    DELAY_MS(2000);
    lcd.show_page(2);                               // Send one framebuffer page, (page 0..7)
                                                    // cheaper partial update of 8 rows

    // Contrast and display modes.
    lcd.set_contrast(0x20);                         // Set contrast, (value 0..255)
                                                    // segment drive current; reset value is 0x7F
    DELAY_MS(800);
    lcd.set_contrast(0x7F);                         // Set contrast, (value 0..255)
    lcd.set_invert(true);                           // Invert display, (on)
                                                    // RAM 0 = pixel on; RAM is unchanged
    DELAY_MS(800);
    lcd.set_invert(false);                          // Invert display, (on)
    lcd.set_all_on(true);                           // Force all pixels on, (on)
                                                    // test mode, RAM is kept
    DELAY_MS(800);
    lcd.set_all_on(false);                          // Force all pixels on, (on)
    lcd.set_flip(true, true);                       // Mirror display, (horizontal, vertical)
                                                    // segment re-map and COM scan direction; framebuffer unchanged
    DELAY_MS(1500);
    lcd.set_flip(false, false);                     // Mirror display, (horizontal, vertical)

    // Hardware vertical scroll and drive tuning.
    for (uint8_t line = 0; line < 64; line += 2) {
        lcd.set_start_line(line);                   // Scroll the image up, (line 0..63)
                                                    // RAM line shown at COM0; the image wraps around
        DELAY_MS(30);
    }
    lcd.set_start_line(0);                          // Scroll the image up, (line 0..63)
    lcd.set_display_offset(0);                      // Set COM offset, (offset 0..63)
                                                    // shifts the COM mapping
    lcd.set_multiplex(64);                          // Set multiplex ratio, (ratio 16..64)
                                                    // number of driven rows
    lcd.set_clock(1, 8);                            // Set clock, (divide 1..16, osc 0..15)
                                                    // divide ratio 1 at the reset oscillator setting
    lcd.set_precharge(2, 2);                        // Set pre-charge, (phase1 1..15, phase2 1..15)
                                                    // pre-charge and discharge periods in display clocks
    lcd.set_com_config(true);                       // Set COM pin configuration, (alternative, remap=false)
                                                    // alternative is the reset value and right for 128 x 64 modules
    lcd.set_vcomh(0x34);                            // Set VCOMH deselect level, (value 0x00..0x3C)
                                                    // 0x34 (about 0.78 x VCC) is the reset value

    // Addressing modes.
    lcd.set_addressing_mode(SSD1309Minimal::ADDR_HORIZONTAL);// Select addressing mode, (mode ADDR_PAGE|ADDR_HORIZONTAL|ADDR_VERTICAL)
                                                    // show() then streams the frame in one transfer
    lcd.show();                                     // Update display, () → bool
    lcd.set_addressing_mode(SSD1309Minimal::ADDR_PAGE);// Select addressing mode, (mode ADDR_PAGE|ADDR_HORIZONTAL|ADDR_VERTICAL)

    // Hardware scrolling (RAM access is refused while a scroll is active).
    lcd.set_scroll_horizontal(true, 0, 7, 7);       // Set horizontal scroll, (right, start_page, end_page, interval 0..7)
                                                    // interval index 7 = 1 frame per step
    lcd.scroll_start();                             // Start scrolling, ()
    DELAY_MS(1000);
    lcd.scroll_stop();                              // Stop scrolling, ()
                                                    // deactivates and rewrites the RAM from the framebuffer
    lcd.set_scroll_area(0, 64);                     // Set vertical scroll area, (top_fixed 0..63, scroll_rows 1..64)
    lcd.set_scroll_vertical(true, 0, 7, 7, 1);      // Set diagonal scroll, (right, start_page, end_page, interval 0..7, rows 1..63)
    lcd.scroll_start();                             // Start scrolling, ()
    DELAY_MS(1000);
    lcd.scroll_stop();                              // Stop scrolling, ()

    // SSD1309 additions: windowed scroll, content scroll, GPIO and command lock.
    lcd.set_scroll_horizontal(false, 0, 7, 7, 8, 120); // Set horizontal scroll, (right, start_page, end_page, interval 0..7, start_col=0, end_col=127)
                                                    // only columns 8..120 scroll; the interval table is 5, 64, 128, 256, 2, 3, 4, 1 frames
    lcd.scroll_start();                             // Start scrolling, ()
    DELAY_MS(1000);
    lcd.scroll_stop();                              // Stop scrolling, ()
    lcd.scroll_content(false, 2, 5, 8, 120);        // Scroll RAM content one column, (right, start_page, end_page, start_col, end_col)
                                                    // moves the window content one column and waits 20 ms; the caller then writes the incoming column
    lcd.set_gpio(3);                                // Set GPIO pin, (mode 0..3)
                                                    // 0 HiZ input off, 1 HiZ input on, 2 output low (reset), 3 output high
    lcd.set_gpio(2);                                // Set GPIO pin, (mode 0..3)
    lcd.set_command_lock(true);                     // Lock the command interface, (lock)
                                                    // 0xFD 0x16: every command except the unlock is ignored
    lcd.set_command_lock(false);                    // Lock the command interface, (lock)
                                                    // 0xFD 0x12

    // Raw commands.
    static const uint8_t nop[1] = {0xE3};
    lcd.send_command(nop, 1);                       // Send raw command stream, (bytes, len)
                                                    // NOP

    // Power.
    lcd.set_display(false);                         // Display on/off, (on)
                                                    // RAM and settings are kept
    DELAY_MS(1000);
    lcd.set_display(true);                          // Display on/off, (on)
    lcd.sleep();                                    // Enter sleep, ()
                                                    // display off; switch VCC off afterwards
    DELAY_MS(1000);
    lcd.wake();                                     // Leave sleep, ()
                                                    // display on and a 100 ms wait (tAF)
}

void setup() {
    Serial.begin(115200);
    delay(2000);
#if defined(ARDUINO_ARCH_ESP32)
    Wire.begin(TEST_SDA, TEST_SCL, 400000);
#else
    Wire.begin();
    Wire.setClock(400000);
#endif
    static I2CConnection conn(Wire, TEST_ADDR);                   // Create I2C connection, (wire, addr=0x3C)
    static SSD1309Full lcd(conn);  // Create SSD1309 driver, (connection, width=128, height=64, external_vcc=true)
    if (!lcd.valid()) {
        PRINT("SSD1309 init failed\n");
        return;
    }
    run(lcd);
}

void loop() {}
