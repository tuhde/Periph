// Auto-generated ESP-IDF test for Mlx90640.
// Mirrors the Zephyr test for Mlx90640; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include <math.h>
#include "Mlx90640.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

// True when every valid pixel lies in the sensor range (-40...300 C).
static bool plausible(const float* v) {
    for (int p = 0; p < 768; p++) if (v[p] == v[p] && (v[p] < -40.0f || v[p] > 300.0f)) return false;
    return true;
}

// Number of valid (non-NaN) pixels.
static int validCount(const float* v) {
    int n = 0;
    for (int p = 0; p < 768; p++) if (v[p] == v[p]) n++;
    return n;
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
    dev_cfg.device_address = Mlx90640Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev, nullptr, nullptr, 2);

    static Mlx90640Minimal minimal(connection);
    check_true(minimal.init(), "minimal_init");
    static float frame[768];
    check_true(minimal.readFrame(frame) && plausible(frame) && validCount(frame) >= 760, "minimal_frame");
    float amb = minimal.readAmbient();
    check_true(amb > -40.0f && amb < 85.0f, "minimal_ambient");

    static Mlx90640Full sensor(connection);
    check_true(sensor.init(), "full_init");
    uint16_t control = sensor.readRegister(0x800D);
    check_true((control & 0x1000) != 0, "control_chess");
    int sp1 = sensor.readSubpage(frame);
    int n = validCount(frame);
    int sp2 = sensor.readSubpage(frame);
    check_true(sp1 >= 0 && sp2 >= 0 && sp1 != sp2, "subpages_alternate");
    check_true(n >= 380 && n <= 384, "subpage_half_valid");
    float px = sensor.readPixel(12, 16);
    check_true(px > -40.0f && px < 300.0f, "read_pixel");
    check_true(isnan(sensor.readPixel(0, 32)) && sensor.lastError() == Mlx90640Minimal::Error::INVALID_ARGUMENT, "read_pixel_range");
    static int16_t raw[832];
    check_true(sensor.readRaw(raw) && raw[778] != 0, "read_raw");

    sensor.clearDataReady();
    check_true(!sensor.dataReady(), "data_ready_cleared");
    vTaskDelay(pdMS_TO_TICKS(1200));
    check_true(sensor.dataReady(), "data_ready_set");

    sensor.setRefreshRate(4.0f);
    check_true(sensor.getRefreshRate() == 4.0f, "refresh_rate");
    check_true(!sensor.setRefreshRate(3.0f) && sensor.lastError() == Mlx90640Minimal::Error::INVALID_ARGUMENT, "refresh_rate_invalid");
    sensor.setResolution(19);
    check_true(sensor.getResolution() == 19, "resolution");
    check_true(sensor.readFrame(frame) && plausible(frame), "frame_19bit");
    sensor.setResolution(18);
    sensor.setSubpageMode(Mlx90640SubpageMode::SUBPAGE1);
    check_true((sensor.readRegister(0x800D) & 0x0079) == 0x0019, "subpage_mode_reg");
    sensor.clearDataReady();
    vTaskDelay(pdMS_TO_TICKS(600));
    sp1 = sensor.readSubpage(frame);
    sp2 = sensor.readSubpage(frame);
    check_true(sp1 == 1 && sp2 == 1, "subpage_repeat");
    sensor.setSubpageMode(Mlx90640SubpageMode::ALTERNATE);
    sensor.setChessMode(false);
    check_true((sensor.readRegister(0x800D) & 0x1000) == 0, "interleaved");
    sensor.setChessMode(true);

    check_true(sensor.setEmissivity(0.95f) && sensor.getEmissivity() > 0.949f && sensor.getEmissivity() < 0.951f, "emissivity_set");
    check_true(!sensor.setEmissivity(0.0f), "emissivity_range");
    sensor.setEmissivity(1.0f);
    sensor.setReflectedTemperature(20.0f);
    check_true(sensor.readFrame(frame) && plausible(frame), "reflected_frame");
    sensor.setReflectedTemperature(NAN);

    uint16_t bad[16];
    check_true(sensor.badPixels(bad, 16) <= 8, "bad_pixels_few");
    sensor.correctBadPixels(true);
    check_true(sensor.readFrame(frame) && validCount(frame) == 768, "corrected_frame_valid");
    sensor.correctBadPixels(false);

    check_true(!sensor.setI2cAddress(0x34) && sensor.lastError() == Mlx90640Minimal::Error::EEPROM_GUARD, "i2c_address_guard");
    check_true(!sensor.writeRegister(0x240C, 0x1901) && sensor.lastError() == Mlx90640Minimal::Error::PROTECTED, "write_register_eeprom");
    check_true(sensor.writeRegister(0x800D, control) && sensor.readRegister(0x800D) == control, "write_register");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
