#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "PCF2116.h"

#ifndef PCF2116_I2C_NODE
#define PCF2116_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef PCF2116_ADDR
#define PCF2116_ADDR 0x3A
#endif

int main(void) {
    const struct device *dev = DEVICE_DT_GET(PCF2116_I2C_NODE);
    I2CConnectionZephyr connection(dev, PCF2116_ADDR);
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
        k_msleep(1000);
    }

    // --- Scroll the display ---
    // The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(false);                             // Shift display, (right) → void
        k_msleep(200);
    }
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(true);                              // Shift display, (right) → void
        k_msleep(200);
    }
    lcd.home();                                               // Return home, () → void

    // --- Cursor and blink ---
    lcd.set_cursor(21, 0);                                    // Move cursor, (col, row) → void
    lcd.cursor(true, false);                                  // Cursor, (on, blink=false) → void
    k_msleep(1500);
    lcd.cursor(true, true);                                   // Cursor, (on, blink=false) → void
    k_msleep(1500);
    lcd.cursor(false, false);                                 // Cursor, (on, blink=false) → void

    lcd.clear();                                              // Clear display, () → void
    lcd.display(false);                                       // Display on/off, (on) → void

    printk("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
