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
                                                              // 1:4 mux, 1/3 bias, display on, RAM cleared
    const uint8_t* seg = PCF8566Full::SEVEN_SEG;
    lcd.set_digit_7seg(0, seg[1] | PCF8566Full::SEG_DP);      // Write one digit, (position 0–11, segments) → bool
                                                              // "1." at RAM column 0 (two columns per digit)
    const uint8_t two_three[2] = {seg[2], seg[3]};
    lcd.write_raw(2, two_three, sizeof(two_three));           // Write raw display data, (address 0–23, data, len) → bool
                                                              // "23" at columns 2–5, one byte per digit in 1:4 mode
    vTaskDelay(pdMS_TO_TICKS(1000));
    lcd.disable();                                            // Disable the display, () → void
                                                              // blanks the panel, RAM is kept
    vTaskDelay(pdMS_TO_TICKS(1000));
    lcd.enable();                                             // Enable the display, () → void
                                                              // shows the RAM contents again
    lcd.set_blink(PCF8566Full::BLINK_2_HZ);                   // Set blinking, (frequency 0–3, alternate_bank=false) → bool
                                                              // blinks the whole display at about 2 Hz
    vTaskDelay(pdMS_TO_TICKS(2000));
    lcd.set_blink(PCF8566Full::BLINK_OFF);                    // Set blinking, (frequency 0–3, alternate_bank=false) → bool
                                                              // stops blinking
    lcd.set_power_saving(true);                               // Set power-saving mode, (on) → void
                                                              // LP = 1: lower current, needs the slower clock
    lcd.set_power_saving(false);                              // Set power-saving mode, (on) → void
                                                              // back to normal mode
    lcd.device_select(0);                                     // Select device, (subaddress 0–7) → bool
                                                              // subaddress counter for cascaded drivers
    lcd.set_mode(1, PCF8566Full::BIAS_1_2);                   // Set drive mode, (backplanes 1–4, bias=BIAS_1_3) → bool
                                                              // static drive, 1/2 bias; E and LP are kept
    uint8_t cpb = lcd.columns_per_byte();                     // Columns per data byte, () → uint8_t
                                                              // 8 in static mode
    (void)cpb;
    lcd.set_bank(1, 0);                                       // Select RAM banks, (input_bank 0/1, output_bank 0/1) → bool
                                                              // write to bank 1 while bank 0 stays displayed
    lcd.set_bank(0, 0);                                       // Select RAM banks, (input_bank 0/1, output_bank 0/1) → bool
                                                              // write to and display bank 0
    lcd.set_mode(4, PCF8566Full::BIAS_1_3);                   // Set drive mode, (backplanes 1–4, bias=BIAS_1_3) → bool
                                                              // back to 1:4 multiplex, 1/3 bias
    lcd.clear();                                              // Clear the display RAM, () → void
                                                              // zero bytes over all 24 columns

    printf("===DONE: 0 passed, 0 failed===\n");
    while (1) vTaskDelay(pdMS_TO_TICKS(1000));
}
