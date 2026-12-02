#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x3A
#endif

#include <Arduino.h>
#include <Wire.h>
#include <Periph.h>

void setup() {
    Serial.begin(115200);
    delay(2000);
#if defined(ARDUINO_ARCH_ESP32)
    Wire.begin(TEST_SDA, TEST_SCL, 100000);
#else
    Wire.begin();                                    // other cores: board's default SDA/SCL
    Wire.setClock(100000);
#endif
    I2CConnection connection(Wire, TEST_ADDR);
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
        delay(1000);
    }

    // --- Scroll the display ---
    // The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(false);                             // Shift display, (right) → void
        delay(200);
    }
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(true);                              // Shift display, (right) → void
        delay(200);
    }
    lcd.home();                                               // Return home, () → void

    // --- Cursor and blink ---
    lcd.set_cursor(21, 0);                                    // Move cursor, (col, row) → void
    lcd.cursor(true, false);                                  // Cursor, (on, blink=false) → void
    delay(1500);
    lcd.cursor(true, true);                                   // Cursor, (on, blink=false) → void
    delay(1500);
    lcd.cursor(false, false);                                 // Cursor, (on, blink=false) → void

    lcd.clear();                                              // Clear display, () → void
    lcd.display(false);                                       // Display on/off, (on) → void

    Serial.println("===DONE: 0 passed, 0 failed===");
}

void loop() { delay(1000); }
