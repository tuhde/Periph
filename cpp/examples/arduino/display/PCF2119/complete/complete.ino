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
    // vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
    // (a board without external supply shows nothing while vlcd is 0).
    PCF2119Full lcd(connection, 2119, 'A', 5.0f);              // Create PCF2119 driver, (connection, variant=2119, charset='A', vlcd=0 V)

    lcd.configure(PCF2119Full::LAYOUT_2_LINES);                // Function set, (layout) → bool
                                                               // layouts: LAYOUT_2_LINES, LAYOUT_1_LINE, LAYOUT_1_LINE_MUX9
    int rows = lcd.rows(), columns = lcd.columns();            // Current layout, () → uint8_t
    (void)rows; (void)columns;
    lcd.set_vlcd(5.0f);                                        // Character-mode LCD voltage, (volts) → bool — 0 = generator off, 2.2 .. 6.5 V
    lcd.set_icon_vlcd(5.0f);                                   // Icon-mode LCD voltage, (volts) → bool
    lcd.set_voltage_multiplier(4);                             // HV generator stages, (stages 2..4) → bool
    lcd.set_temperature_coefficient(0);                        // Temperature coefficient, (level 0..3) → bool
    lcd.clear();                                               // Clear display, () → void
                                                               // fills DDRAM with spaces, cursor to home (2 ms)
    lcd.print_at(0, 0, "Complete example");                    // Write text, (col, row, text) → void
    lcd.set_cursor(0, 1);                                      // Move cursor, (col, row) → void
    lcd.write("Cursor + blink");                               // Write text at the cursor, (text) → void
    lcd.cursor(true, true);                                    // Cursor, (on, blink=false) → void
    delay(2000);
    lcd.cursor(false, false);                                  // Cursor, (on, blink=false) → void

    static const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    static const uint8_t arrow[8] = {0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00};
    lcd.create_char(8, heart);                                 // Define user character, (index 0..15, rows[8]) → bool
                                                               // 8 rows of 5 bits into CGRAM, address counter back where it was
    lcd.create_char(9, arrow);                                 // Define user character, (index 0..15, rows[8]) → bool
    lcd.clear();                                               // Clear display, () → void
    lcd.set_cursor(0, 0);                                      // Move cursor, (col, row) → void
    lcd.write("I ");                                           // Write text at the cursor, (text) → void
    lcd.write_char(8);                                         // Write raw character code, (code) → void
    static const uint8_t codes[] = {0x20, 0x41, 0x42, 0x43, 0x20, 9};
    lcd.write_chars(codes, sizeof(codes));                     // Write raw character codes, (codes, len) → void
    delay(2000);

    lcd.clear();                                               // Clear display, () → void
    lcd.set_entry_mode(true, false);                           // Entry mode, (increment, shift=false) → void
    lcd.print_at(0, 0, "Shift display ->");                    // Write text, (col, row, text) → void
    lcd.print_at(0, 1, "0123456789ABCDEF");                    // Write text, (col, row, text) → void
    delay(1000);
    for (int i = 0; i < 6; i++) {
        lcd.shift_display(true);                               // Shift display, (right) → void
        delay(300);
    }
    lcd.home();                                                // Return home, () → void — undoes the display shift
    lcd.shift_cursor(true);                                    // Shift cursor, (right) → void
    delay(1000);

    lcd.set_icon(0, true);                                     // Icon on/off, (index 0..159, on, blink=false) → bool
    lcd.set_icon(1, true, true);                               // Icon on/off, (index 0..159, on, blink=false) → bool
    lcd.set_icon_mode(false, true, false);                     // Icon control, (icons_only, blink=false, direct=false) → void
                                                               // direct = true must NOT be used with an external VLCD supply
    delay(1500);
    lcd.clear_icons();                                         // All icons off, () → void
    lcd.set_orientation(true, true);                           // Mirror columns / rows, (mirror_columns, mirror_rows) → void
    delay(1000);
    lcd.set_orientation(false, false);                         // Mirror columns / rows, (mirror_columns, mirror_rows) → void
    lcd.set_screen(false);                                     // Split-screen column connection, (mirrored) → void

    lcd.display(false);                                        // Display on/off, (on) → void
    delay(800);
    lcd.display(true);                                         // Display on/off, (on) → void
    lcd.reset_by_instruction();                                // Re-run the initialisation sequence, () → void
    bool busy = false; uint8_t address = 0;
    lcd.read_busy(busy, address);                              // Busy flag and address counter, (busy&, address&) → bool — needs a connection that can read

    Serial.println("===DONE: 0 passed, 0 failed===");
}

void loop() { delay(1000); }
