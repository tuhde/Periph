#include <stdio.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "PCF2116.h"

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x3A);
    PCF2116Full lcd(connection);                              // Create PCF2116 driver, (connection, layout=LAYOUT_2X24, generator=false)
    lcd.configure(PCF2116Full::LAYOUT_2X24);                  // Function set, (layout, generator=false) → bool

    // --- Define the degree sign and a heart ---
    // Two user characters in CGRAM; they are written to the display as codes 0 and 1.
    static const uint8_t degree[8] = {0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00};
    static const uint8_t heart[8]  = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    lcd.create_char(0, degree);                               // Define user character, (index 0..15, rows[8]) → bool
    lcd.create_char(1, heart);                                // Define user character, (index 0..15, rows[8]) → bool

    // --- Static title line ---
    lcd.clear();                                              // Clear display, () → void
    lcd.print_at(0, 0, "Periph PCF2116 status");              // Write text, (col, row, text) → void

    // --- Uptime counter once per second ---
    // Row 1 shows the counter, a temperature with the degree sign and a heart.
    for (int seconds = 0; seconds < 10; seconds++) {
        char line[16];
        snprintf(line, sizeof(line), "Up %3d s  21.5", seconds);
        lcd.set_cursor(0, 1);                                 // Move cursor, (col, row) → void
        lcd.write(line);                                      // Write text at the cursor, (text) → void
        lcd.write_char(0);                                    // Write raw character code, (code) → void
        lcd.write("C ");                                      // Write text at the cursor, (text) → void
        lcd.write_char(1);                                    // Write raw character code, (code) → void
        sleep_ms(1000);
    }

    // --- Scroll the display ---
    // The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(false);                             // Shift display, (right) → void
        sleep_ms(200);
    }
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(true);                              // Shift display, (right) → void
        sleep_ms(200);
    }
    lcd.home();                                               // Return home, () → void

    // --- Cursor and blink ---
    lcd.set_cursor(21, 0);                                    // Move cursor, (col, row) → void
    lcd.cursor(true, false);                                  // Cursor, (on, blink=false) → void
    sleep_ms(1500);
    lcd.cursor(true, true);                                   // Cursor, (on, blink=false) → void
    sleep_ms(1500);
    lcd.cursor(false, false);                                 // Cursor, (on, blink=false) → void

    lcd.clear();                                              // Clear display, () → void
    lcd.display(false);                                       // Display on/off, (on) → void

    printf("===DONE: 0 passed, 0 failed===\n");
    while (true) sleep_ms(1000);
}
