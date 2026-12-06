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
                                                            // direct drive, bank A, all 32 segments off

    lcd.write_segments(0x0000FFFF);         // Write all segments, (bits 32-bit mask) → void
                                            // S1–S16 on, S17–S32 off, one transaction
    usleep((1000) * 1000);
    lcd.set_segment(1, false);              // Set segment, (segment 1–32, on=true) → bool
                                            // S1 off, the shadow copy keeps the other 15
    lcd.set_segment(32, true);              // Set segment, (segment 1–32, on=true) → bool
                                            // S32 on
    usleep((1000) * 1000);
    const uint8_t raw0[] = {0x7F, 0x00, 0x70, 0x00};
    lcd.write_raw(raw0, sizeof(raw0));      // Write raw bank-A bytes, (data 1–4 bytes) → bool
                                            // registers 0–3: S1–S7, none, S21–S23, none
    usleep((1000) * 1000);
    lcd.clear();                            // Clear display, () → void
                                            // all 32 segments off
    lcd.write_bank(1, 0x55555555);          // Load a display memory, (bank 0/1, bits 32-bit mask) → bool
                                            // fills bank B while bank A stays displayed
    lcd.show_bank(1);                       // Display a bank, (bank 0/1) → bool
                                            // control byte only: flips to bank B, data untouched
    usleep((1000) * 1000);
    lcd.show_bank(0);                       // Display a bank, (bank 0/1) → bool
                                            // back to bank A (blank)
    lcd.set_mode(true);                     // Select drive mode, (duplex) → void
                                            // duplex: 64 segments on BP1 + BP2
    lcd.write_duplex(0x0000FFFF, 0x7FFF0000);  // Write both backplanes, (bp1 mask, bp2 mask) → void
                                               // one 8-byte transaction, SBV advances by 1
    lcd.set_segment_duplex(1, 2, true);     // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → bool
                                            // S1 on BP2
    usleep((1000) * 1000);
    lcd.set_mode(false);                    // Select drive mode, (duplex) → void
                                            // back to direct drive
    lcd.set_subaddress(0);                  // Select cascade device, (subaddress 0–7) → bool
                                            // V5:V3 of the next control bytes; no bus access
    const uint8_t raw1[] = {0x0F, 0x00, 0x70, 0x00};
    lcd.write_raw_at(0, raw1, sizeof(raw1));  // Write at a segment byte vector, (sbv 0–63, data) → bool
                                              // SBV 0 = device 0, register 0; +2 per byte in direct drive
    lcd.output_expander(0x0000000F);        // Use outputs as expander, (bits 32-bit mask) → void
                                            // S1–S4 driven, same as write_segments
    usleep((1000) * 1000);
    lcd.clear();                            // Clear display, () → void
                                            // all 32 segments off

    printf("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
