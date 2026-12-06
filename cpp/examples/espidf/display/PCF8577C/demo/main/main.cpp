// Auto-generated ESP-IDF example for PCF8577C (Minimal).
// Mirrors the Arduino PCF8577C_Minimal example using the
// I2CConnectionESPIDF connection.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF8577C.h"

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

    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = 0x3A;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    PCF8577CFull lcd(connection);                           // Create PCF8577C driver, (connection)

    // --- Segment walk: light S1…S32 one at a time ---
    // Each single-segment update changes the shadow copy and sends one 5-byte transaction.
    for (int s = 1; s <= 32; s++) {
        lcd.set_segment(s, true);           // Set segment, (segment 1–32, on=true) → bool
        vTaskDelay(pdMS_TO_TICKS(50));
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
        vTaskDelay(pdMS_TO_TICKS(500));
    }
    lcd.show_bank(0);                       // Display a bank, (bank 0/1) → bool
    lcd.clear();                            // Clear display, () → void

    // --- Duplex: walk S1…S32 on BP1, then on BP2 ---
    // Duplex drive doubles the capacity to 64 segments; even registers drive BP1, odd BP2.
    // The register layout is the same, so the data written above is still in place.
    lcd.set_mode(true);                     // Select drive mode, (duplex) → void
    for (int s = 1; s <= 32; s++) {
        lcd.set_segment_duplex(s, 1, true);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → bool
        vTaskDelay(pdMS_TO_TICKS(50));
        lcd.set_segment_duplex(s, 1, false);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → bool
    }
    for (int s = 1; s <= 32; s++) {
        lcd.set_segment_duplex(s, 2, true);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → bool
        vTaskDelay(pdMS_TO_TICKS(50));
        lcd.set_segment_duplex(s, 2, false);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → bool
    }

    // --- Finish: blank both backplanes, back to direct drive ---
    lcd.write_duplex(0, 0);                 // Write both backplanes, (bp1 mask, bp2 mask) → void
    lcd.set_mode(false);                    // Select drive mode, (duplex) → void
    lcd.clear();                            // Clear display, () → void

    printf("===DONE: 0 passed, 0 failed===\n");
    while (1) vTaskDelay(pdMS_TO_TICKS(1000));
}
