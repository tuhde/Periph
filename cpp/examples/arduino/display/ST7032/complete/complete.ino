// Blank or solid display? Check contrast (set_contrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x3E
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
    // Link: the controller is addressed at 0x3E, SCL at most 400 kHz.
    I2CCharLcdConnection link(connection);               // Create I2C character LCD link, (connection)
    ST7032Full lcd(link);                                    // Create ST7032 driver, (connection, lines=2, columns=16, supply=SUPPLY_3V3, contrast=-1)

    lcd.clear();                                              // Clear display, () → void
                                                              // spaces to all DDRAM, cursor to (0, 0) (2 ms)
    lcd.print_at(0, 0, "Complete example");                   // Write text, (col, row, text) → void
                                                              // ASCII 0x20..0x7D, anything else becomes '?'
    lcd.set_cursor(0, 1);                                     // Move cursor, (col, row) → void
                                                              // out-of-range positions are ignored
    lcd.write("Cursor + blink");                              // Write text at the cursor, (text) → void
    lcd.cursor(true, true);                                   // Cursor, (on, blink=false) → void
                                                              // underline cursor plus blinking block
    link.delay_ms(2000);                                      // Wait, (ms) → void
    lcd.cursor(false);                                        // Cursor, (on, blink=false) → void

    const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    lcd.create_char(0, heart);                                // Define user character, (index 0..7, rows[8]) → void
                                                              // 8 rows of 5 bits into CGRAM, DDRAM address restored
    lcd.clear();                                              // Clear display, () → void
    lcd.write("I ");                                          // Write text at the cursor, (text) → void
    lcd.write_char(0);                                        // Write raw character code, (code) → void
                                                              // codes 0..7 show the CGRAM characters
    link.delay_ms(2000);                                      // Wait, (ms) → void

    lcd.set_contrast(16);                                     // Contrast, (value 0..63) → void
                                                              // table 1: Power byte + Contrast low byte
    link.delay_ms(1000);                                      // Wait, (ms) → void
    lcd.set_contrast(56);                                     // Contrast, (value 0..63) → void
    link.delay_ms(1000);                                      // Wait, (ms) → void
    lcd.set_contrast(40);                                     // Contrast, (value 0..63) → void
                                                              // 40 is the 3.3 V preset
    lcd.set_booster(true);                                    // Voltage booster, (on) → void
    lcd.set_follower(true, 4);                                // Voltage follower, (on, ratio 0..7) → void
                                                              // 1 + Rb/Ra = 2
    lcd.set_bias(false);                                      // LCD bias, (quarter) → void
                                                              // false = 1/5 bias
    lcd.set_osc_frequency(4);                                 // Internal oscillator, (value 0..7) → void
                                                              // 4 = 183 Hz frame frequency (reset value)

    lcd.home();                                               // Return home, () → void
                                                              // address 0 and display shift undone, DDRAM kept
    lcd.shift_cursor(true);                                   // Move cursor, (right) → void
                                                              // one cell without writing
    lcd.set_ddram_address(16);                                // Raw DDRAM address, (address 0x00..0x7F) → void
                                                              // first cell right of the visible window
    lcd.write("hidden text");                                 // Write text at the cursor, (text) → void
    for (int i = 0; i < 16; i++) {
        lcd.shift_display(false);                             // Shift display, (right) → void
                                                              // scrolls every row, DDRAM unchanged
        link.delay_ms(200);                                   // Wait, (ms) → void
    }
    lcd.return_home();                                        // Return home, () → void

    lcd.set_entry_mode(false, false);                         // Entry mode, (increment, shift=false) → void
                                                              // the cursor now moves left after each character
    lcd.print_at(15, 1, "desrever");                          // Write text, (col, row, text) → void
    lcd.set_entry_mode(true, false);                          // Entry mode, (increment, shift=false) → void
    link.delay_ms(2000);                                      // Wait, (ms) → void

    lcd.clear();                                              // Clear display, () → void
    lcd.print_at(0, 0, "Double height");                      // Write text, (col, row, text) → void
    lcd.set_double_height(true);                              // Double height, (on) → void
                                                              // one line of 16 characters, only row 0 addressable
    link.delay_ms(2000);                                      // Wait, (ms) → void
    lcd.set_double_height(false);                             // Double height, (on) → void

    lcd.icon(true);                                           // ICON display, (on) → void
                                                              // the reference module has no icons
    lcd.write_icon(0, 0x10);                                  // Write ICON RAM, (address 0..15, value) → void
    lcd.icon(false);                                          // ICON display, (on) → void

    lcd.send_command(0x0C);                                   // Raw instruction, (value) → void
                                                              // display on, cursor off; bypasses address tracking
    lcd.set_cursor(0, 0);                                     // Move cursor, (col, row) → void
    lcd.send_data(0x2A);                                      // Raw data byte, (value) → void
                                                              // writes '*' at the cursor
    link.delay_ms(1000);                                      // Wait, (ms) → void

    lcd.display(false);                                       // Display on/off, (on) → void
                                                              // DDRAM content is kept
    link.delay_ms(800);                                       // Wait, (ms) → void
    lcd.display(true);                                        // Display on/off, (on) → void

    Serial.println("===DONE: 0 passed, 0 failed===");
}

void loop() { delay(1000); }
