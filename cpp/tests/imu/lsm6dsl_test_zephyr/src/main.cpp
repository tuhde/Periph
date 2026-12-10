#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include <stdio.h>
#include <math.h>
#include "I2CConnectionZephyr.h"
#include "LSM6DSL.h"

#ifndef LSM6DSL_I2C_NODE
#define LSM6DSL_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef LSM6DSL_ADDR
#define LSM6DSL_ADDR 0x6A
#endif

#define CHECK(l, c) check_true((c), (l))
#define DELAY_MS_T(ms) k_sleep(K_MSEC(ms))

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printk("PASS %s\n", label); passed++; }
    else       { printk("FAIL %s\n", label); failed++; }
}

int main(void) {
    const struct device *dev = DEVICE_DT_GET(LSM6DSL_I2C_NODE);
    I2CConnectionZephyr connection(dev, LSM6DSL_ADDR);
    LSM6DSLFull imu(connection);

    // The constructor already verified WHO_AM_I (it aborts on a mismatch).
    float ax, ay, az, gx, gy, gz;
    imu.accel(ax, ay, az);
    float mag = sqrtf(ax * ax + ay * ay + az * az);
    CHECK("gravity magnitude", mag > 7.0f && mag < 12.6f);
    imu.gyro(gx, gy, gz);
    CHECK("gyro finite", gx > -10.0f && gx < 10.0f && gy > -10.0f && gy < 10.0f && gz > -10.0f && gz < 10.0f);

    float a[3], g[3], tc;
    imu.read_all(a, g, tc);
    CHECK("read_all temp range", tc > -40.0f && tc < 85.0f);
    CHECK("temperature matches", fabsf(imu.temperature() - tc) < 5.0f);

    int16_t rax, ray, raz, rgx, rgy, rgz;
    imu.accel_raw(rax, ray, raz);
    imu.gyro_raw(rgx, rgy, rgz);
    float rmag = sqrtf((float)rax * rax + (float)ray * ray + (float)raz * raz);
    CHECK("accel_raw gravity", rmag > 8000.0f && rmag < 24000.0f);
    (void)rgx; (void)rgy; (void)rgz;

    imu.enable_timestamp(true);
    uint32_t ts1 = imu.timestamp();
    DELAY_MS_T(200);
    CHECK("timestamp advances", imu.timestamp() != ts1);

    imu.configure_accel(1, 5);
    imu.configure_gyro(2, 5);
    DELAY_MS_T(200);
    imu.accel(ax, ay, az);
    mag = sqrtf(ax * ax + ay * ay + az * az);
    CHECK("accel after reconfig", mag > 7.0f && mag < 12.6f);
    imu.configure_accel();
    imu.configure_gyro();
    imu.configure_gyro_filters(true, 1);
    DELAY_MS_T(200);

    imu.configure_fifo(6, 4, 1, 1, 30);
    DELAY_MS_T(500);
    uint16_t count = imu.fifo_count();
    CHECK("fifo_count non-zero", count > 0);
    uint8_t fifo[96];
    uint16_t got = imu.read_fifo(fifo, sizeof(fifo) / 2);
    CHECK("read_fifo returns words", got > 0);
    imu.reset_fifo();
    imu.configure_fifo(0);
    DELAY_MS_T(100);

    imu.configure_pedometer();
    imu.enable_pedometer(true);
    DELAY_MS_T(100);
    CHECK("step_count readable", imu.step_count() < 100);
    imu.enable_pedometer(false);

    imu.configure_tap();
    imu.configure_free_fall();
    imu.configure_orientation();
    uint16_t status = imu.poll_interrupt();
    CHECK("poll_interrupt callable", status != 0xFFFF);
    (void)status; (void)count;

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}