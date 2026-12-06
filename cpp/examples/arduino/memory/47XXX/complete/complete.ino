#include <Arduino.h>
#include <Wire.h>
#include <Periph.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>

#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x50
#endif

I2CConnection connection(Wire, TEST_ADDR, nullptr, nullptr, 2);   // 2-byte SRAM address
I2CConnection control(Wire, TEST_ADDR - 0x38);                  // control registers (0x18...)
EERAM47XXXFull ram(connection, 512, control);                         // Create 47XXX driver, (connection, size, control_connection) → void

static void say(const char* fmt, ...) {
    char b[96];
    va_list a;
    va_start(a, fmt);
    vsnprintf(b, sizeof(b), fmt, a);
    va_end(a);
    Serial.print(b);
}

void setup() {
    Serial.begin(115200);
    delay(2000);
#if defined(ESP32)
    Wire.begin(TEST_SDA, TEST_SCL, 400000);
#else
    Wire.begin();
    Wire.setClock(400000);
#endif
    say("Size: %u bytes\n", (unsigned)ram.size());                         // Get array size, () → uint16_t
    ram.set_max_chunk(16);                                                  // Set max bytes per bus transaction, (max_chunk 1–32=30) → void
    say("max_chunk: %u\n", (unsigned)ram.max_chunk());                     // Get max bytes per bus transaction, () → uint8_t

    ram.write_byte(0x0010, 0xA5);                                           // Write a single byte, (address 0–size-1, value 0–255) → bool
                                                                            // no write cycle, no polling
    uint8_t b = ram.read_byte(0x0010);                                      // Read a single byte, (address 0–size-1) → uint8_t
    say("Byte: 0x%02X\n", (unsigned)b);

    uint8_t block[40];
    for (uint8_t i = 0; i < 40; i++) block[i] = i;
    ram.write(0x0100, block, 40);                                           // Sequential write, (address, data, length) → bool
                                                                            // split into max_chunk-byte transactions
    uint8_t back[40];
    ram.read(0x0100, back, 40);                                             // Sequential read, (address, buf, length) → bool
    say("Block[39]: %u\n", (unsigned)back[39]);
    ram.fill(0x0100, 40, 0xFF);                                             // Fill a range, (address, length, value=0) → bool
    ram.read(0x0100, back, 8);
    say("After fill: 0x%02X\n", (unsigned)back[0]);

    say("STATUS: 0x%02X\n", (unsigned)ram.read_status());                  // Read the STATUS register, () → uint8_t
    say("AM: %d\n", (int)ram.array_modified());                           // Array modified since last Store/Recall, () → bool
    say("ASE: %d\n", (int)ram.auto_store_enabled());                      // Auto-Store enabled, () → bool
    ram.set_auto_store(true);                                               // Enable/disable Auto-Store, (enable) → void
                                                                            // non-volatile; waits TWC (1 ms)
    say("EVENT: %d\n", (int)ram.event());                                 // Hardware Store seen on HS, () → bool
    ram.clear_event();                                                      // Clear the EVENT flag, () → void
    say("BP: %u\n", (unsigned)ram.block_protect());                       // Get block-protect bits, () → uint8_t
    ram.set_block_protect(0);                                               // Set block-protect bits, (bp 0–7) → bool
                                                                            // 1 = upper 1/64 … 7 = whole array

    ram.store();                                                            // Software Store SRAM → EEPROM, () → void
                                                                            // waits TSTORE (8 ms / 25 ms)
    ram.recall();                                                           // Software Recall EEPROM → SRAM, () → void
                                                                            // waits TRECALL (2 ms / 5 ms)
    ram.read(0x0100, back, 8);
    say("Recalled: 0x%02X\n", (unsigned)back[0]);
}

void loop() {
    delay(1000);
}
