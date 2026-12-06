#include <cstdio>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "PCF8577C.h"

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env)       : 1;
    uint8_t addr = addr_env ? (uint8_t)strtol(addr_env, nullptr, 0) : 0x3A;
    I2CConnectionLinux connection(bus, addr);

    PCF8577CFull lcd(connection);                           // Create PCF8577C driver, (connection)

    // --- Segment walk: light S1…S32 one at a time ---
    // Each single-segment update changes the shadow copy and sends one 5-byte transaction.
    for (int s = 1; s <= 32; s++) {
        lcd.set_segment(s, true);           // Set segment, (segment 1–32, on=true) → bool
        usleep((50) * 1000);
    }
    lcd.clear();                            // Clear display, () → void

    // --- Two images, flipped with the BANK bit ---
    // Direct drive keeps two complete images (bank A = even, bank B = odd registers).
    // Loading a bank does not change what is shown; flipping to it sends only the
    // control byte, so the flip costs a single byte on the bus.
    lcd.write_segments(0x55555555);         // Write all segments, (bits 32-bit mask) → void
    lcd.write_bank(1, 0x2AAAAAAA);          // Load a display memory, (bank 0/1, bits 32-bit mask) → bool
    for (int i = 0; i <= 5; i++) {
        lcd.show_bank(i % 2);               // Display a bank, (bank 0/1) → bool
        usleep((500) * 1000);
    }
    lcd.show_bank(0);                       // Display a bank, (bank 0/1) → bool
    lcd.clear();                            // Clear display, () → void

    // --- Duplex: walk S1…S32 on BP1, then on BP2 ---
    // Duplex drive doubles the capacity to 64 segments; even registers drive BP1, odd BP2.
    // The register layout is the same, so the data written above is still in place.
    lcd.set_mode(true);                     // Select drive mode, (duplex) → void
    for (int s = 1; s <= 32; s++) {
        lcd.set_segment_duplex(s, 1, true);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → bool
        usleep((50) * 1000);
        lcd.set_segment_duplex(s, 1, false);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → bool
    }
    for (int s = 1; s <= 32; s++) {
        lcd.set_segment_duplex(s, 2, true);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → bool
        usleep((50) * 1000);
        lcd.set_segment_duplex(s, 2, false);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → bool
    }

    // --- Finish: blank both backplanes, back to direct drive ---
    lcd.write_duplex(0, 0);                 // Write both backplanes, (bp1 mask, bp2 mask) → void
    lcd.set_mode(false);                    // Select drive mode, (duplex) → void
    lcd.clear();                            // Clear display, () → void

    printf("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
