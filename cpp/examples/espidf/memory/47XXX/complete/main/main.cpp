#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "esp_timer.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "47XXX.h"

static void sleep_ms(unsigned ms) { vTaskDelay(pdMS_TO_TICKS(ms)); }
static i2c_master_dev_handle_t add_device(i2c_master_bus_handle_t bus, uint8_t addr) {
    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = addr;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);
    return dev;
}

extern "C" void app_main(void) {
    i2c_master_bus_config_t bus_cfg = {};
    bus_cfg.i2c_port = I2C_NUM_0;
    bus_cfg.sda_io_num = static_cast<gpio_num_t>(21);
    bus_cfg.scl_io_num = static_cast<gpio_num_t>(22);
    bus_cfg.clk_source = I2C_CLK_SRC_DEFAULT;
    bus_cfg.glitch_ignore_cnt = 7;
    bus_cfg.flags.enable_internal_pullup = true;
    i2c_master_bus_handle_t bus;
    i2c_new_master_bus(&bus_cfg, &bus);

    I2CConnectionESPIDF connection(add_device(bus, 0x50), nullptr, nullptr, 2);   // Create SRAM connection, (dev, int=null, en=null, reg_bytes=2)
    I2CConnectionESPIDF control(add_device(bus, 0x18), nullptr, nullptr, 1);      // Create control connection, (dev, int=null, en=null, reg_bytes=1)
    EERAM47XXXFull ram(connection, 512, control);                         // Create 47XXX driver, (connection, size, control_connection) → void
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
}
