// Auto-generated ESP-IDF test for HD44780.
// Mirrors the Zephyr test for HD44780; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF8574CharLcdConnection.h"
#include "HD44780.h"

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
    dev_cfg.device_address = 0x27;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    PCF8574CharLcdConnection link(connection);
    HD44780Minimal lcd(link);
    lcd.clear();
    lcd.print_at(0, 0, "HD44780 test");
    lcd.set_cursor(30, 5);  // out of range, ignored
    lcd.write("21\xC2\xB0""C");
    lcd.write_char(0x41);
    lcd.home();
    check_true(lcd.valid() && connection.ok(), "minimal");

    // The driver is write-only: every call must complete without a bus error (a NACK sets
    // ok() to false); the display is judged by eye.
    HD44780Full full(link);
    full.display(true);
    full.cursor(true, true);
    full.cursor(false);
    full.set_entry_mode(true, false);
    full.shift_display(true);
    full.shift_display(false);
    full.shift_cursor(true);
    full.shift_cursor(false);
    full.set_ddram_address(0x10);
    full.home();
    check_true(connection.ok(), "display_control");

    static const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    const bool chars_ok = full.create_char(0, heart) && !full.create_char(8, heart);
    full.set_cursor(0, 1);
    full.write_char(0);
    full.backlight(false);
    full.backlight(true);
    full.send_command(0x0C);
    full.send_data(0x2A);
    check_true(chars_ok && connection.ok(), "custom_char_and_raw");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    while (1) vTaskDelay(pdMS_TO_TICKS(1000));
}
