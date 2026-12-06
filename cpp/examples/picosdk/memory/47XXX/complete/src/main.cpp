#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "47XXX.h"

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 400 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x50, nullptr, nullptr, 2);   // Create SRAM connection, (i2c, addr, int=null, en=null, reg_bytes=2)
    I2CConnectionPicoSDK control(i2c0, 0x18, nullptr, nullptr, 1);      // Create control connection, (i2c, addr=0x18, int=null, en=null, reg_bytes=1)
    EERAM47XXXFull ram(connection, 512, control);                         // Create 47XXX driver, (connection, size, control_connection) → void

    stdio_init_all();
    sleep_ms(2000);  // let USB CDC enumerate
    printf("Size: %u bytes\n", (unsigned)ram.size());                         // Get array size, () → uint16_t
    ram.set_max_chunk(16);                                                  // Set max bytes per bus transaction, (max_chunk 1–32=30) → void
    printf("max_chunk: %u\n", (unsigned)ram.max_chunk());                     // Get max bytes per bus transaction, () → uint8_t

    ram.write_byte(0x0010, 0xA5);                                           // Write a single byte, (address 0–size-1, value 0–255) → bool
                                                                            // no write cycle, no polling
    uint8_t b = ram.read_byte(0x0010);                                      // Read a single byte, (address 0–size-1) → uint8_t
    printf("Byte: 0x%02X\n", (unsigned)b);

    uint8_t block[40];
    for (uint8_t i = 0; i < 40; i++) block[i] = i;
    ram.write(0x0100, block, 40);                                           // Sequential write, (address, data, length) → bool
                                                                            // split into max_chunk-byte transactions
    uint8_t back[40];
    ram.read(0x0100, back, 40);                                             // Sequential read, (address, buf, length) → bool
    printf("Block[39]: %u\n", (unsigned)back[39]);
    ram.fill(0x0100, 40, 0xFF);                                             // Fill a range, (address, length, value=0) → bool
    ram.read(0x0100, back, 8);
    printf("After fill: 0x%02X\n", (unsigned)back[0]);

    printf("STATUS: 0x%02X\n", (unsigned)ram.read_status());                  // Read the STATUS register, () → uint8_t
    printf("AM: %d\n", (int)ram.array_modified());                           // Array modified since last Store/Recall, () → bool
    printf("ASE: %d\n", (int)ram.auto_store_enabled());                      // Auto-Store enabled, () → bool
    ram.set_auto_store(true);                                               // Enable/disable Auto-Store, (enable) → void
                                                                            // non-volatile; waits TWC (1 ms)
    printf("EVENT: %d\n", (int)ram.event());                                 // Hardware Store seen on HS, () → bool
    ram.clear_event();                                                      // Clear the EVENT flag, () → void
    printf("BP: %u\n", (unsigned)ram.block_protect());                       // Get block-protect bits, () → uint8_t
    ram.set_block_protect(0);                                               // Set block-protect bits, (bp 0–7) → bool
                                                                            // 1 = upper 1/64 … 7 = whole array

    ram.store();                                                            // Software Store SRAM → EEPROM, () → void
                                                                            // waits TSTORE (8 ms / 25 ms)
    ram.recall();                                                           // Software Recall EEPROM → SRAM, () → void
                                                                            // waits TRECALL (2 ms / 5 ms)
    ram.read(0x0100, back, 8);
    printf("Recalled: 0x%02X\n", (unsigned)back[0]);
    while (true) sleep_ms(1000);
    return 0;
}
