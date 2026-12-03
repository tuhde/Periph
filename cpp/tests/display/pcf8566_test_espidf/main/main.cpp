// Auto-generated ESP-IDF test for PCF8566.
// Mirrors the Zephyr test for PCF8566; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF8566.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static void check_near(float val, float lo, float hi, const char *label) {
    if (val >= lo && val <= hi) { printf("PASS %s\n", label); passed++; }
    else { printf("FAIL %s: %.4f not in [%.4f, %.4f]\n",
                  label, (double)val, (double)lo, (double)hi); failed++; }
}

static void check_eq_u8(uint8_t val, uint8_t expected, const char *label) {
    if (val == expected) { printf("PASS %s\n", label); passed++; }
    else { printf("FAIL %s: 0x%02X != 0x%02X\n", label, val, expected); failed++; }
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

    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = 0x3E;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    // The PCF8566 is write-only: every call must complete without a bus error
    // (a NACK sets ok() to false); the display is judged by eye.
    PCF8566Minimal lcd(connection);
    check_true(connection.ok(), "init");
    for (uint8_t p = 0; p < 12; p++) lcd.set_digit_7seg(p, PCF8566Minimal::SEVEN_SEG[p % 10]);
    check_true(connection.ok(), "set_digit_7seg");
    uint8_t all[12];
    for (uint8_t i = 0; i < 12; i++) all[i] = PCF8566Minimal::SEVEN_SEG[8] | PCF8566Minimal::SEG_DP;
    check_true(lcd.write_raw(0, all, sizeof(all)) && connection.ok(), "write_raw");
    lcd.clear();
    check_true(connection.ok(), "clear");

    PCF8566Full full(connection);
    check_true(connection.ok() && full.columns_per_byte() == 2, "full_init");
    full.disable();
    full.enable();
    check_true(connection.ok(), "disable_enable");
    check_true(full.set_blink(PCF8566Full::BLINK_2_HZ) && full.set_blink(PCF8566Full::BLINK_OFF) && connection.ok(),
               "set_blink");
    full.set_power_saving(true);
    full.set_power_saving(false);
    check_true(connection.ok(), "set_power_saving");
    check_true(full.set_mode(1, PCF8566Full::BIAS_1_2) && full.columns_per_byte() == 8 && connection.ok(),
               "set_mode_static");
    check_true(full.set_bank(1, 1) && full.set_bank(0, 0) && connection.ok(), "set_bank");
    check_true(full.set_blink(PCF8566Full::BLINK_1_HZ, true) && full.set_blink(PCF8566Full::BLINK_OFF) &&
               connection.ok(), "set_blink_alternate");
    check_true(full.device_select(0) && connection.ok(), "device_select");
    check_true(full.set_mode(4, PCF8566Full::BIAS_1_3) && connection.ok(), "restore_1_4");
    full.clear();
    check_true(connection.ok(), "clear_full");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    while (1) vTaskDelay(pdMS_TO_TICKS(1000));
}
