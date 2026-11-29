#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "TEA5767.h"

#define OUT printf
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))


static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { OUT("PASS %s\n", label); passed++; }
    else      { OUT("FAIL %s\n", label); failed++; }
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
    dev_cfg.device_address = 0x60;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    TEA5767Full fm(connection, 100.0f);

    check_true(fm.is_ready(), "is_ready after init");
    float f = fm.frequency();
    check_true(f > 99.9f && f < 100.1f, "frequency near 100.0 MHz");

    check_true(fm.set_frequency(97.5f), "set_frequency accepts 97.5 MHz");
    f = fm.frequency();
    check_true(f > 97.4f && f < 97.6f, "set_frequency: frequency near 97.5 MHz");
    check_true(!fm.set_frequency(120.0f), "set_frequency rejects 120 MHz");

    TEA5767Status s = fm.read_status();
    check_true(s.signal_level <= 15, "signal_level in range");
    check_true(s.if_counter <= 127, "if_counter in range");

    fm.mute(true);
    fm.mute(false);
    f = fm.frequency();
    check_true(f > 97.4f && f < 97.6f, "mute/unmute keeps frequency");

    float found = 0.0f;
    bool ok = fm.seek(true, found);
    f = fm.frequency();
    check_true(!ok || (f > found - 0.06f && f < found + 0.06f), "seek: frequency matches chip");

    check_true(fm.configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_32K, false,
                            TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID),
               "configure: low-side injection");
    fm.set_frequency(100.0f);
    f = fm.frequency();
    check_true(f > 99.9f && f < 100.1f, "low-side injection: frequency near 100.0 MHz");
    fm.configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_32K, true,
                 TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID);

    fm.standby(true);
    DELAY_MS(10);
    fm.standby(false);
    check_true(fm.is_ready(), "after standby cycle: is_ready");

    OUT("===DONE: %d passed, %d failed===\n", passed, failed);
}
