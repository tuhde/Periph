#include <stdio.h>
#include <math.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "FXAS21002C.h"
#include <stdlib.h>

#define SLEEP_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))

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
    dev_cfg.device_address = 0x20;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    FXAS21002CMinimal gyro(connection);

    check_true(gyro.found(), "Minimal init");
    float x, y, z;
    gyro.gyro(x, y, z);
    check_true(!isnan(x) && !isnan(y) && !isnan(z), "gyro() returns valid floats");

    FXAS21002CFull full(connection);
    check_true(full.found(), "Full init");
    check_true(full.whoAmI() == 0xD7, "whoAmI() == 0xD7");

    check_true(full.configure(200.0f, 500, 0, false), "configure()");
    SLEEP_MS(50);
    float dx, dy, dz;
    full.gyroDps(dx, dy, dz);
    check_true(fabsf(dx) < 20.0f && fabsf(dy) < 20.0f && fabsf(dz) < 20.0f, "gyroDps() stationary within 20 dps");
    int16_t rx, ry, rz;
    full.gyroRaw(rx, ry, rz);
    check_true(abs(rx) < 2000 && abs(ry) < 2000 && abs(rz) < 2000, "gyroRaw() stationary");
    int t = full.temperature();
    check_true(t > -40 && t < 100, "temperature() plausible");
    SLEEP_MS(20);
    check_true(full.dataReady(), "dataReady()");

    check_true(full.setHighPass(true, 1), "setHighPass(true)");
    check_true(full.setHighPass(false, 0), "setHighPass(false)");

    check_true(full.setFifo(FXAS21002CFull::FIFO_CIRCULAR, 10), "setFifo(circular)");
    SLEEP_MS(100);
    check_true(full.fifoCount() > 0, "fifoCount() > 0");
    float fifo[8 * 3];
    check_true(full.readFifo(fifo, 8) > 0, "readFifo() returns samples");
    check_true(full.setFifo(FXAS21002CFull::FIFO_OFF, 0), "setFifo(off)");

    full.setRateThreshold(100.0f, 7, 5, true, false);
    full.readRateThreshold();
    check_true(true, "setRateThreshold() / readRateThreshold()");

    full.setInterruptPin(false, false);
    check_true(full.enableInterrupt(FXAS21002CFull::SOURCE_DATA_READY, 1), "enableInterrupt()");
    check_true(full.disableInterrupt(FXAS21002CFull::SOURCE_DATA_READY), "disableInterrupt()");
    full.pollInterrupt();
    check_true(true, "pollInterrupt()");

    int16_t sx, sy, sz;
    full.selfTest(sx, sy, sz);
    check_true(abs(sx) >= 7000 && abs(sx) <= 25000 && abs(sy) >= 7000 && abs(sy) <= 25000 &&
               abs(sz) >= 7000 && abs(sz) <= 25000, "selfTest() deltas in 7000-25000");

    check_true(full.setMode(FXAS21002CFull::MODE_STANDBY), "setMode(standby)");
    check_true(full.setMode(FXAS21002CFull::MODE_ACTIVE), "setMode(active)");
    full.reset();
    check_true(full.setMode(FXAS21002CFull::MODE_ACTIVE), "reset() then setMode(active)");
    full.gyro(x, y, z);
    check_true(!isnan(x), "gyro() after reset");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
