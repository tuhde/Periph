// Auto-generated ESP-IDF test for BU9796.
// Mirrors the Zephyr test for BU9796; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "BU9796.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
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
    dev_cfg.device_address = BU9796Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    BU9796Minimal lcd(connection);                           // Create BU9796 driver, (connection)
    check_true(lcd.init(), "init");                          // Run start sequence, () → bool

    bool ok = lcd.setSegment(0, 0) && lcd.setSegment(14, 7); // Set one segment, (seg, com, on) → bool
    const uint8_t raw[2] = {0xFF, 0x81};
    ok = ok && lcd.writeRaw(5, raw, 2) && lcd.update() && lcd.clear();
    check_true(ok, "write_segments");

    BU9796Full full(connection);                             // Create BU9796 Full driver, (connection)
    full.init();
    check_true((full.readRegister(2) & 0x04) != 0, "reg2_display_on");  // Read register, (which 1–2) → int
    check_true((full.readRegister(2) & 0x30) == 0x20, "reg2_fixed_bits");

    full.setContrast(17);                                    // Set EVR, (evr 0–31) → bool
    check_true((full.readRegister(1) & 0x1F) == 17, "reg1_evr");
    full.setContrast(0);
    check_true((full.readRegister(1) & 0x1F) == 0, "reg1_evr_zero");

    full.setDuty(false);                                     // Set duty, (duty8) → bool
    bool dutyQuarter = (full.readRegister(1) & 0x40) != 0;
    full.setDuty(true);
    check_true(dutyQuarter && (full.readRegister(1) & 0x40) == 0, "reg1_duty");

    full.setFrameRate(233);                                  // Set frame frequency, (hz) → bool
    check_true((full.readRegister(1) & 0x80) != 0, "reg1_frsel");
    full.setFrameRate(50);
    check_true((full.readRegister(2) >> 6) == 3 && (full.readRegister(1) & 0x80) == 0, "reg2_frame_frequency");
    full.setFrameRate(80);

    full.allPixels(BU9796Full::PIXELS_ON);                   // All-pixel mode, (mode) → bool
    check_true((full.readRegister(2) & 0x03) == 0x02, "reg2_apon");
    full.allPixels(BU9796Full::PIXELS_OFF);
    check_true((full.readRegister(2) & 0x03) == 0x01, "reg2_apoff");
    full.allPixels(BU9796Full::PIXELS_NORMAL);
    check_true((full.readRegister(2) & 0x03) == 0, "reg2_normal");

    full.setInversion(true);                                 // Set drive waveform, (line) → bool
    int line = full.readRegister(2) & 0x08;
    full.setInversion(false);
    check_true(line != (full.readRegister(2) & 0x08), "reg2_waveform_toggles");

    full.displayOff();                                       // Display off, () → bool
    check_true((full.readRegister(2) & 0x04) == 0, "reg2_display_off");
    full.displayOn();                                        // Display on, () → bool

    full.setSegment(4, 3);
    check_true(full.getPixel(4, 3) && !full.getPixel(4, 2), "get_pixel");  // Read shadow pixel, (seg, com) → bool

    full.softwareReset();                                    // Software reset, () → bool
    check_true((full.readRegister(2) & 0x04) == 0, "software_reset_display_off");
    full.update();
    full.displayOn();
    check_true((full.readRegister(2) & 0x04) != 0, "display_on_after_reset");
    full.displayOff();

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
