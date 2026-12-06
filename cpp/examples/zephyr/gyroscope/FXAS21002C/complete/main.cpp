#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/drivers/i2c.h>
#include <I2CConnectionZephyr.h>
#include <FXAS21002C.h>
#include <stdio.h>

#include <math.h>
#include <stdint.h>

#define LOG(fmt, ...) printf(fmt "\n", ##__VA_ARGS__)
#define SLEEP_MS(ms) k_sleep(K_MSEC(ms))
#define NOW_MS() ((uint32_t)k_uptime_get())

#ifndef FXAS21002C_I2C_NODE
#define FXAS21002C_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef FXAS21002C_ADDR
#define FXAS21002C_ADDR 0x20
#endif

int main(void) {
    const struct device* i2c_dev = DEVICE_DT_GET(FXAS21002C_I2C_NODE);
    if (!device_is_ready(i2c_dev)) {
        printf("I2C device not ready\n");
        return 0;
    }

    I2CConnectionZephyr conn(i2c_dev, FXAS21002C_ADDR);
    FXAS21002CFull gyro(conn);

    gyro.configure(200.0f, 500, 0, false);                       // Configure ADC, (odrHz, fullScaleDps, bandwidth 0-2, doubleRange) -> bool
    // sets ODR=200 Hz, full scale=±500 dps, LPF widest, FS_DOUBLE off

    gyro.setHighPass(true, 1);                                   // Set high-pass filter, (enable, cutoff 0-3) -> bool
    // enables the HPF with cutoff code 1

    gyro.setFifo(FXAS21002CFull::FIFO_CIRCULAR, 16);             // Configure FIFO, (mode FIFO_OFF/FIFO_CIRCULAR/FIFO_STOP, watermark 0-32) -> bool
    // circular buffer with a watermark flag at 16 samples

    gyro.setRateThreshold(100.0f, 7, 5, true, false);            // Set rate threshold, (thresholdDps, axes mask, count, latch, clearOnBelow) -> void
    // flags |rate| above 100 dps on any axis for 5 samples, latched

    gyro.setInterruptPin(false, false);                          // Set INT pin electrical mode, (activeHigh, openDrain) -> void
    // INT pins active-low push-pull

    gyro.enableInterrupt(FXAS21002CFull::SOURCE_RATE_THRESHOLD, 1); // Enable interrupt source, (source, pin 1/2) -> bool
    // routes the rate-threshold event to INT1

    gyro.setWrapToOne(false);                                    // Set auto-increment wrap, (enable) -> void
    // register pointer wraps to STATUS after OUT_Z_LSB

    LOG("WHO_AM_I: 0x%02X", gyro.whoAmI());                      // Read WHO_AM_I, () -> uint8_t
    // returns 0xD7

    LOG("temperature: %d degC", (int)gyro.temperature());        // Read temperature, () -> int8_t degC
    LOG("status: 0x%02X", gyro.readStatus());                    // Read DR_STATUS, () -> uint8_t

    static float fifo[32 * 3];
    while (true) {
        if (gyro.dataReady()) {                                  // Check data ready, () -> bool
            float x, y, z;
            gyro.gyro(x, y, z);                                  // Read angular rate, () -> rad/s
            float dx, dy, dz;
            gyro.gyroDps(dx, dy, dz);                            // Read angular rate, () -> deg/s
            int16_t rx, ry, rz;
            gyro.gyroRaw(rx, ry, rz);                            // Read raw counts, () -> int16_t x3
            LOG("rad/s=(%.3f,%.3f,%.3f) dps=(%.1f,%.1f,%.1f) raw=(%d,%d,%d)",
                (double)x, (double)y, (double)z, (double)dx, (double)dy, (double)dz, rx, ry, rz);
            if (gyro.fifoCount() >= 16) {                        // Read FIFO sample count, () -> uint8_t
                size_t n = gyro.readFifo(fifo, 32);              // Drain the FIFO, (buffer, maxSamples) -> size_t, rad/s
                LOG("FIFO: %u samples", (unsigned)n);
            }
            uint8_t flags = gyro.pollInterrupt();                // Read interrupt sources, () -> uint8_t
            if (flags & FXAS21002CFull::SOURCE_RATE_THRESHOLD) {
                LOG("rate threshold: 0x%02X", gyro.readRateThreshold()); // Read RT_SRC (clears latch), () -> uint8_t
            }
        }
        SLEEP_MS(10);
    }
    return 0;
}
