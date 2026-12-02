#include <cstdio>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "PCF2116.h"

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env)       : 1;
    uint8_t addr = addr_env ? (uint8_t)strtol(addr_env, nullptr, 0) : 0x3A;
    I2CConnectionLinux connection(bus, addr);

    PCF2116Full lcd(connection);                              // Create PCF2116 driver, (connection, layout=LAYOUT_2X24, generator=false)

    lcd.configure(PCF2116Full::LAYOUT_2X24, false);           // Function set, (layout, generator=false) → bool
                                                          // layouts: LAYOUT_1X24, LAYOUT_2X12, LAYOUT_2X24, LAYOUT_4X12
    int lines = lcd.lines(), columns = lcd.columns();         // Current layout, () → uint8_t
    (void)lines; (void)columns;
    lcd.clear();                                              // Clear display, () → void
                                                          // fills DDRAM with spaces, cursor to home (2 ms)
    lcd.print_at(0, 0, "Complete example");                   // Write text, (col, row, text) → void
    lcd.set_cursor(0, 1);                                     // Move cursor, (col, row) → void
    lcd.write("Cursor + blink");                              // Write text at the cursor, (text) → void
    lcd.cursor(true, true);                                   // Cursor, (on, blink=false) → void
    usleep((2000) * 1000);
    lcd.cursor(false, false);                                 // Cursor, (on, blink=false) → void

    static const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    static const uint8_t arrow[8] = {0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00};
    lcd.create_char(0, heart);                                // Define user character, (index 0..15, rows[8]) → bool
                                                          // 8 rows of 5 bits into CGRAM, address counter back to DDRAM 0
    lcd.create_char(9, arrow);                                // Define user character, (index 0..15, rows[8]) → bool
    lcd.clear();                                              // Clear display, () → void
    lcd.set_cursor(0, 0);                                     // Move cursor, (col, row) → void
    lcd.write("I ");                                          // Write text at the cursor, (text) → void
    lcd.write_char(0);                                        // Write raw character code, (code) → void
    static const uint8_t codes[] = {0x20, 0x41, 0x42, 0x43, 0x20, 9};
    lcd.write_chars(codes, sizeof(codes));                    // Write raw character codes, (codes, len) → void
    usleep((2000) * 1000);

    lcd.clear();                                              // Clear display, () → void
    lcd.set_entry_mode(true, false);                          // Entry mode, (increment, shift=false) → void
    lcd.print_at(0, 0, "Shift display ->");                   // Write text, (col, row, text) → void
    lcd.print_at(0, 1, "0123456789ABCDEFGHIJKLMN");           // Write text, (col, row, text) → void
    usleep((1000) * 1000);
    for (int i = 0; i < 6; i++) {
        lcd.shift_display(true);                              // Shift display, (right) → void
        usleep((300) * 1000);
    }
    lcd.home();                                               // Return home, () → void — undoes the display shift
    lcd.shift_cursor(true);                                   // Shift cursor, (right) → void
    usleep((1000) * 1000);

    lcd.display(false);                                       // Display on/off, (on) → void
    usleep((800) * 1000);
    lcd.display(true);                                        // Display on/off, (on) → void
    lcd.reset_by_instruction();                               // Initialisation by instruction, () → void — datasheet Table 9
    bool busy = false; uint8_t address = 0;
    lcd.read_busy(busy, address);                             // Busy flag and address counter, (busy&, address&) → bool — needs a connection that can read

    printf("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
