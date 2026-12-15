// Blank or solid display? Check contrast (set_contrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
#include <stdio.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "I2CCharLcdConnection.h"
#include "ST7032.h"

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x3E);
    // Two-row status display on a 2 x 16 I2C module (Newhaven NHD-C0216CiZ, 3.3 V).
    I2CCharLcdConnection link(connection);               // Create I2C character LCD link, (connection)
    ST7032Full lcd(link);                                    // Create ST7032 driver, (connection, lines=2, columns=16, supply=SUPPLY_3V3, contrast=-1)

    // --- Load the bar-graph characters ---
    // CGRAM characters 0..4 have 1..5 pixel columns filled from the left, so a progress
    // bar can grow one pixel column at a time.
    for (uint8_t index = 0; index < 5; index++) {
        uint8_t rows[8];
        for (uint8_t i = 0; i < 8; i++) rows[i] = (0x1F << (4 - index)) & 0x1F;
        lcd.create_char(index, rows);                         // Define user character, (index 0..7, rows[8]) → void
    }

    // --- Title ---
    lcd.print_at(0, 0, "Periph ST7032");                      // Write text, (col, row, text) → void

    // --- Progress bar, ten updates per second ---
    // 16 cells of 5 columns give 80 steps.
    for (int step = 0; step <= 80; step++) {
        lcd.set_cursor(0, 1);                                 // Move cursor, (col, row) → void
        for (int i = 0; i < step / 5; i++) lcd.write_char(4); // Write raw character code, (code) → void
        if (step % 5) lcd.write_char(step % 5 - 1);           // Write raw character code, (code) → void
        link.delay_ms(100);                                   // Wait, (ms) → void
    }

    // --- Contrast sweep ---
    for (int c = 24; c <= 56; c++) {
        lcd.set_contrast(c);                                  // Contrast, (value 0..63) → void
        link.delay_ms(80);                                    // Wait, (ms) → void
    }
    lcd.set_contrast(40);                                     // Contrast, (value 0..63) → void

    // --- Marquee: shift the whole display ---
    lcd.print_at(0, 1, "Shifted display ");                   // Write text, (col, row, text) → void
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(true);                              // Shift display, (right) → void
        link.delay_ms(250);                                   // Wait, (ms) → void
    }
    lcd.return_home();                                        // Return home, () → void

    // --- Double-height message ---
    lcd.clear();                                              // Clear display, () → void
    lcd.set_double_height(true);                              // Double height, (on) → void
    lcd.print_at(0, 0, "Periph ST7032");                      // Write text, (col, row, text) → void
    link.delay_ms(3000);                                      // Wait, (ms) → void
    lcd.set_double_height(false);                             // Double height, (on) → void
    lcd.clear();                                              // Clear display, () → void

    printf("===DONE: 0 passed, 0 failed===\n");
    while (true) sleep_ms(1000);
}
