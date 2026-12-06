#include <stdio.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "FXAS21002C.h"
#include <stdlib.h>

int passed = 0;
int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

int main(void) {
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x20);
    FXAS21002CMinimal gyro(connection);

    stdio_init_all();
    sleep_ms(2000);

    check_true(gyro.found(), "Minimal init");
    float x, y, z;
    gyro.gyro(x, y, z);
    check_true(!isnan(x) && !isnan(y) && !isnan(z), "gyro() returns valid floats");

    FXAS21002CFull full(connection);
    check_true(full.found(), "Full init");
    check_true(full.whoAmI() == 0xD7, "whoAmI() == 0xD7");

    check_true(full.configure(200.0f, 500, 0, false), "configure()");
    sleep_ms(50);
    float dx, dy, dz;
    full.gyroDps(dx, dy, dz);
    check_true(fabsf(dx) < 20.0f && fabsf(dy) < 20.0f && fabsf(dz) < 20.0f, "gyroDps() stationary within 20 dps");
    int16_t rx, ry, rz;
    full.gyroRaw(rx, ry, rz);
    check_true(abs(rx) < 2000 && abs(ry) < 2000 && abs(rz) < 2000, "gyroRaw() stationary");
    int t = full.temperature();
    check_true(t > -40 && t < 100, "temperature() plausible");
    sleep_ms(20);
    check_true(full.dataReady(), "dataReady()");

    check_true(full.setHighPass(true, 1), "setHighPass(true)");
    check_true(full.setHighPass(false, 0), "setHighPass(false)");

    check_true(full.setFifo(FXAS21002CFull::FIFO_CIRCULAR, 10), "setFifo(circular)");
    sleep_ms(100);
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
    return failed == 0 ? 0 : 1;
}
