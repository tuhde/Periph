// Auto-generated ESP-IDF test for PCF2119.
// Mirrors the Zephyr test for PCF2119; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF2119.h"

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
    dev_cfg.device_address = 0x3A;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    PCF2119Minimal lcd(connection, 2119, 'A', 5.0f);
    lcd.clear();
    lcd.print_at(0, 0, "PCF2119 test");
    lcd.set_cursor(30, 5);  // out of range, ignored
    lcd.write("caf\xC3\xA9");  // non-ASCII becomes '?'
    lcd.write_char(0x41);
    lcd.home();
    check_true(connection.ok(), "minimal");

    // The chip has no ID register and the drivers are write-only: every call must complete
    // without a bus error (a NACK sets ok() to false); the display is judged by eye.
    PCF2119Full full(connection, 2119, 'A', 5.0f);
    check_true(full.configure(PCF2119Full::LAYOUT_2_LINES) && full.rows() == 2 && full.columns() == 16,
               "configure");
    check_true(!full.configure(9), "configure_invalid");
    full.display(true);
    full.cursor(true, true);
    full.cursor(false, false);
    full.set_entry_mode(true, false);
    full.shift_display(true);
    full.shift_display(false);
    full.shift_cursor(true);
    full.shift_cursor(false);
    full.home();
    check_true(connection.ok(), "display_control");

    check_true(full.set_vlcd(5.0f) && full.set_icon_vlcd(5.0f) && full.set_voltage_multiplier(4) &&
               full.set_temperature_coefficient(0) && !full.set_vlcd(7.0f) && connection.ok(), "voltage");
    full.set_orientation(true, true);
    full.set_orientation(false, false);
    full.set_screen(false);
    check_true(connection.ok(), "orientation");

    static const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    static const uint8_t codes[3] = {8, 9, 9};
    bool chars_ok = full.create_char(8, heart) && full.create_char(9, heart);
    full.write_chars(codes, sizeof(codes));
    check_true(chars_ok && !full.create_char(16, heart) && connection.ok(), "custom_chars");

    bool icons_ok = full.set_icon(0, true) && full.set_icon(1, true, true) && !full.set_icon(160, true);
    full.set_icon_mode(false, true, false);
    full.set_icon_mode(false, false, false);
    full.clear_icons();
    check_true(icons_ok && connection.ok(), "icons");

    full.reset_by_instruction();
    check_true(connection.ok(), "reset_by_instruction");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    while (1) vTaskDelay(pdMS_TO_TICKS(1000));
}
