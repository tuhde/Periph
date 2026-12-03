// Auto-generated ESP-IDF example for PCF8566 (Minimal).
// Mirrors the Arduino PCF8566_Minimal example using the
// I2CConnectionESPIDF connection.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF8566.h"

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
    dev_cfg.device_address = 0x3E;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    PCF8566Full lcd(connection);                              // Create PCF8566 driver, (connection)
    const uint8_t* seg = PCF8566Full::SEVEN_SEG;
    uint32_t clock_s = 12u * 3600u;                         // no RTC: the clock starts at 12.00.00

    // --- Clock: HH.MM.SS once per second ---
    // Six digits in 1:4 mode take one byte each (two RAM columns per digit), so
    // one write_raw() from address 0 updates the whole time in one transaction;
    // from the 11th second on, a "set" press is simulated: the chip blinks the
    // display at 1 Hz by itself while the host keeps updating the RAM.
    for (int i = 0; i < 15; i++) {
        if (i == 10) lcd.set_blink(PCF8566Full::BLINK_1_HZ);  // Set blinking, (frequency 0–3, alternate_bank=false) → bool
        uint32_t hms[3] = {(clock_s / 3600u) % 24u, (clock_s / 60u) % 60u, clock_s % 60u};
        uint8_t data[6];
        for (int k = 0; k < 3; k++) {
            data[2 * k] = seg[hms[k] / 10];
            data[2 * k + 1] = seg[hms[k] % 10] | (k < 2 ? PCF8566Full::SEG_DP : 0);  // decimal points as separators
        }
        lcd.write_raw(0, data, sizeof(data));                 // Write raw display data, (address 0–23, data, len) → bool
        clock_s++;
        vTaskDelay(pdMS_TO_TICKS(1000));
    }
    lcd.set_blink(PCF8566Full::BLINK_OFF);                    // Set blinking, (frequency 0–3, alternate_bank=false) → bool

    // --- Alternate-bank blinking in static mode ---
    // In static mode only RAM bit 0 drives BP0, so bank 1 (bit 2) is free for a
    // second image; with alternate-bank blinking the chip swaps the two banks
    // at the blink rate. Each byte covers eight segment outputs.
    lcd.set_mode(1, PCF8566Full::BIAS_1_2);                   // Set drive mode, (backplanes 1–4, bias=BIAS_1_3) → bool
    uint8_t cpb = lcd.columns_per_byte();                     // Columns per data byte, () → uint8_t
    (void)cpb;
    const uint8_t image_a[3] = {0x55, 0x55, 0x55};
    const uint8_t image_b[3] = {0xAA, 0xAA, 0xAA};
    lcd.set_bank(0, 0);                                       // Select RAM banks, (input_bank 0/1, output_bank 0/1) → bool
    lcd.write_raw(0, image_a, sizeof(image_a));               // Write raw display data, (address 0–23, data, len) → bool
    lcd.set_bank(1, 0);                                       // Select RAM banks, (input_bank 0/1, output_bank 0/1) → bool
    lcd.write_raw(0, image_b, sizeof(image_b));               // Write raw display data, (address 0–23, data, len) → bool
    lcd.set_blink(PCF8566Full::BLINK_1_HZ, true);             // Set blinking, (frequency 0–3, alternate_bank=false) → bool
    vTaskDelay(pdMS_TO_TICKS(5000));

    // --- Shut down: power-saving, blank, clear ---
    // Power-saving needs the slower 21–48 kHz clock; then the display is blanked
    // and the RAM cleared, leaving the chip ready for the next start.
    lcd.set_blink(PCF8566Full::BLINK_OFF);                    // Set blinking, (frequency 0–3, alternate_bank=false) → bool
    lcd.set_bank(0, 0);                                       // Select RAM banks, (input_bank 0/1, output_bank 0/1) → bool
    lcd.set_power_saving(true);                               // Set power-saving mode, (on) → void
    lcd.disable();                                            // Disable the display, () → void
    lcd.clear();                                              // Clear the display RAM, () → void

    printf("===DONE: 0 passed, 0 failed===\n");
    while (1) vTaskDelay(pdMS_TO_TICKS(1000));
}
