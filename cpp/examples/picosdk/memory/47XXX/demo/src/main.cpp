#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "47XXX.h"

static uint32_t now_ms(void) { return to_ms_since_boot(get_absolute_time()); }

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 400 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x50, nullptr, nullptr, 2);   // Create SRAM connection, (i2c, addr, int=null, en=null, reg_bytes=2)
    I2CConnectionPicoSDK control(i2c0, 0x18, nullptr, nullptr, 1);      // Create control connection, (i2c, addr=0x18, int=null, en=null, reg_bytes=1)
    EERAM47XXXFull ram(connection, 2048, control);                        // Create 47XXX driver, (connection, size, control_connection) → void

    stdio_init_all();
    sleep_ms(2000);  // let USB CDC enumerate
    // --- Power-fail-safe boot counter ---
    // A 4-byte big-endian counter at 0x000. With Auto-Store enabled and a VCAP
    // capacitor fitted it survives every power cut.
    uint8_t raw[4];
    ram.read(0x0000, raw, 4);                                               // Sequential read, (address, buf, length) → bool
    uint32_t counter = (((uint32_t)raw[0] << 24) | ((uint32_t)raw[1] << 16) | ((uint32_t)raw[2] << 8) | raw[3]) + 1;
    raw[0] = counter >> 24; raw[1] = counter >> 16; raw[2] = counter >> 8; raw[3] = counter;
    ram.write(0x0000, raw, 4);                                              // Sequential write, (address, data, length) → bool
    printf("Boot count: %u\n", (unsigned)counter);

    // --- STATUS ---
    ram.set_auto_store(true);                                               // Enable/disable Auto-Store, (enable) → void
    printf("AM=%d ASE=%d BP=%u EVENT=%d\n",
          (int)ram.array_modified(),                                        // Array modified, () → bool
          (int)ram.auto_store_enabled(),                                    // Auto-Store enabled, () → bool
          (unsigned)ram.block_protect(),                                    // Get block-protect bits, () → uint8_t
          (int)ram.event());                                                // Hardware Store seen on HS, () → bool

    // --- Logger: 100 records of 16 bytes, back-to-back with no delays ---
    // SRAM has no write cycle, so the records go in at full bus speed.
    const uint16_t LOG_BASE = 0x0010, RECORD = 16, COUNT = 100;
    uint8_t rec[RECORD] = {0};
    uint32_t t0 = now_ms();
    for (uint16_t i = 0; i < COUNT; i++) {
        rec[0] = i >> 8; rec[1] = (uint8_t)i;
        rec[4] = raw[0]; rec[5] = raw[1]; rec[6] = raw[2]; rec[7] = raw[3];
        ram.write(LOG_BASE + i * RECORD, rec, RECORD);                      // Sequential write, (address, data, length) → bool
    }
    uint32_t dt = now_ms() - t0;
    if (dt == 0) dt = 1;
    printf("Logged %u bytes in %u ms = %u B/s\n", (unsigned)(COUNT * RECORD), (unsigned)dt,
          (unsigned)((uint32_t)COUNT * RECORD * 1000u / dt));

    // --- Store, scramble, Recall ---
    ram.write(0x0000, raw, 4);                                              // Sequential write, (address, data, length) → bool
    ram.store();                                                            // Software Store SRAM → EEPROM, () → void
    uint8_t scrambled[4] = {0xFF, 0xFF, 0xFF, 0xFF};
    ram.write(0x0000, scrambled, 4);
    ram.recall();                                                           // Software Recall EEPROM → SRAM, () → void
    uint8_t again[4];
    ram.read(0x0000, again, 4);
    printf("Counter survived recall: %s\n", memcmp(again, raw, 4) == 0 ? "yes" : "no");

    // --- Block protect: upper 1/64 (0x7E0-0x7FF on a 2048-byte part) ---
    // A write to a protected address is NACKed by the chip and not stored.
    const uint16_t last = ram.size() - 1;                                   // Get array size, () → uint16_t
    ram.write_byte(last, 0x55);                                             // Write a single byte, (address, value) → bool
    ram.set_block_protect(1);                                               // Set block-protect bits, (bp 0–7) → bool
    ram.write_byte(last, 0xAA);
    printf("Protected byte unchanged: %s\n", ram.read_byte(last) == 0x55 ? "yes" : "no");  // Read a single byte, (address) → uint8_t
    ram.set_block_protect(0);
    ram.clear_event();                                                      // Clear the EVENT flag, () → void
    ram.fill(LOG_BASE, COUNT * RECORD, 0);                                  // Fill a range, (address, length, value=0) → bool
    while (true) sleep_ms(1000);
    return 0;
}
