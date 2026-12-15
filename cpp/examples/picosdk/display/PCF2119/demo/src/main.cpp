#include <stdio.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "PCF2119.h"

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x3A);
    // vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
    // (a board without external supply shows nothing while vlcd is 0).
    PCF2119Full lcd(connection, 2119, 'A', 5.0f);              // Create PCF2119 driver, (connection, variant=2119, charset='A', vlcd=0 V)

    // --- Define the degree sign and a heart ---
    // Two user characters in CGRAM (codes 8 and 9; codes 0..7 share the icon patterns).
    static const uint8_t degree[8] = {0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00};
    static const uint8_t heart[8]  = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    lcd.create_char(8, degree);                                // Define user character, (index 0..15, rows[8]) → bool
    lcd.create_char(9, heart);                                 // Define user character, (index 0..15, rows[8]) → bool

    // --- Static title line ---
    lcd.clear();                                               // Clear display, () → void
    lcd.print_at(0, 0, "Periph PCF2119");                      // Write text, (col, row, text) → void

    // --- Uptime counter once per second ---
    // Row 1 shows the counter, a temperature with the degree sign and a heart.
    for (int seconds = 0; seconds < 10; seconds++) {
        char line[16];
        snprintf(line, sizeof(line), "Up %3d s 21.5", seconds);
        lcd.set_cursor(0, 1);                                  // Move cursor, (col, row) → void
        lcd.write(line);                                       // Write text at the cursor, (text) → void
        lcd.write_char(8);                                     // Write raw character code, (code) → void
        lcd.write("C");                                        // Write text at the cursor, (text) → void
        lcd.write_char(9);                                     // Write raw character code, (code) → void
        sleep_ms(1000);
    }

    // --- Light the first 10 icons one by one ---
    // A module without icon segments shows nothing for the icon steps.
    for (int i = 0; i < 10; i++) {
        lcd.set_icon(i, true);                                 // Icon on/off, (index 0..159, on, blink=false) → bool
        sleep_ms(200);
    }

    // --- Let one icon blink ---
    lcd.set_icon(3, true, true);                               // Icon on/off, (index 0..159, on, blink=false) → bool
    lcd.set_icon_mode(false, true, false);                     // Icon control, (icons_only, blink=false, direct=false) → void
    sleep_ms(3000);
    lcd.set_icon_mode(false, false, false);                    // Icon control, (icons_only, blink=false, direct=false) → void

    // --- Scroll the display ---
    // The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(false);                              // Shift display, (right) → void
        sleep_ms(200);
    }
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(true);                               // Shift display, (right) → void
        sleep_ms(200);
    }
    lcd.home();                                                // Return home, () → void

    // --- Rotate by 180 degrees and back ---
    lcd.set_orientation(true, true);                           // Mirror columns / rows, (mirror_columns, mirror_rows) → void
    sleep_ms(2000);
    lcd.set_orientation(false, false);                         // Mirror columns / rows, (mirror_columns, mirror_rows) → void

    lcd.clear_icons();                                         // All icons off, () → void
    lcd.clear();                                               // Clear display, () → void
    lcd.display(false);                                        // Display on/off, (on) → void

    printf("===DONE: 0 passed, 0 failed===\n");
    while (true) sleep_ms(1000);
}
