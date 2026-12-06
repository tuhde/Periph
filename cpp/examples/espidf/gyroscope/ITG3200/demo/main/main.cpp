#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include <math.h>
#include "ITG3200.h"

#define P(...) printf(__VA_ARGS__)
#define DELAY(ms) vTaskDelay(pdMS_TO_TICKS(ms))

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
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
    dev_cfg.device_address = ITG3200Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    // Resolution sweep (9-12 bit, one reading per conversion time), then thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2, OS in interrupt mode.
    // Warm the sensor with a finger to trigger it; then shutdown/wake and the
    // defaults (TOS 80 °C, THYS 75 °C) are restored.
    ITG3200Full sensor(connection);                            // Create ITG3200 Full driver, (connection)
    sensor.init();                                           // Write the default configuration, () → void

    char a[32], b[32], c[32];
    P("WHO_AM_I 0x%02X\n", sensor.whoAmI());                 // Read WHO_AM_I, () → uint8_t

    // --- Calibrate the zero-rate offset with the board at rest ---
    P("Keep the board still: calibrating...\n");
    DELAY(500);
    float ox, oy, oz;
    sensor.calibrate(100, ox, oy, oz);                       // Calibrate, (samples, x, y, z) → bool
    P("offset %s %s %s deg/s\n", fmt3(a, sizeof(a), ox), fmt3(b, sizeof(b), oy), fmt3(c, sizeof(c), oz));

    // --- Integrate the Z rate at 100 Hz for 10 s ---
    sensor.setSampleRate(100.0f);                            // Set sample rate, (hz) → bool
    P("Rotate the board about Z for 10 s\n");
    float heading = 0.0f;
    for (int i = 0; i < 1000; ++i) {
        float x, y, z;
        sensor.readGyro(x, y, z);                            // Read angular rates, () → x, y, z in °/s
        heading += z * 0.01f;
        DELAY(10);
    }
    P("heading change %s deg\n", fmt3(a, sizeof(a), heading));

    // --- Noise at rest for three low-pass settings ---
    static const uint16_t bandwidths[3] = { 256, 42, 5 };
    for (int k = 0; k < 3; ++k) {
        sensor.setDlpf(bandwidths[k]);                       // Set low-pass bandwidth, (bandwidthHz) → bool
        DELAY(50);
        float sum = 0.0f, sumSq = 0.0f;
        for (int i = 0; i < 100; ++i) {
            float x, y, z;
            sensor.readGyro(x, y, z);
            sum += z;
            sumSq += z * z;
            DELAY(10);
        }
        float mean = sum / 100.0f;
        float var = sumSq / 100.0f - mean * mean;
        float sigma = var > 0.0f ? sqrtf(var) : 0.0f;
        P("%d Hz low-pass: noise %s deg/s\n", (int)bandwidths[k], fmt3(a, sizeof(a), sigma));
    }

    P("temperature %s C\n", fmt3(a, sizeof(a), sensor.readTemperature())); // Read temperature, () → °C

    // --- Data-ready flag reads, then sleep/wake and axis standby ---
    sensor.configureInterrupt(false, false, true, true);     // Configure INT pin, (activeLow, openDrain, latch, anyReadClear) → void
    sensor.enableInterrupt(ITG3200Full::SOURCE_DATA_READY);  // Enable source, (source) → bool
    int ready = 0;
    for (int i = 0; i < 100; ++i) {
        if (sensor.pollInterrupt() & ITG3200Full::SOURCE_DATA_READY) ++ready;  // Read INT_STATUS, () → uint8_t
        DELAY(10);
    }
    P("data-ready flags in 1 s: %d\n", ready);
    sensor.disableInterrupt(ITG3200Full::SOURCE_DATA_READY); // Disable source, (source) → bool

    sensor.sleep();                                          // Enter sleep mode, () → void
    DELAY(500);
    sensor.wake();                                           // Leave sleep mode, () → void
    sensor.setStandby(true, false, false);                   // Set axis standby, (x, y, z) → void
    DELAY(500);
    sensor.setStandby(false, false, false);
    int16_t rx, ry, rz;
    sensor.readRaw(rx, ry, rz);                              // Read raw counts, () → int16_t x3
    P("raw %d %d %d\n", (int)rx, (int)ry, (int)rz);
    sensor.reset();                                          // Reset, () → void
}
