#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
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

static void onData(uint8_t status) {
    P("data ready 0x%02X\n", (unsigned)status);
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

    ITG3200Full sensor(connection);                            // Create ITG3200 Full driver, (connection)
    sensor.init();                                           // Write the default configuration, () → void
    // ±2000 °/s, 256 Hz low-pass, 1 kHz output rate, PLL on the X gyro.

    char a[32], b[32], c[32];
    P("WHO_AM_I 0x%02X\n", sensor.whoAmI());                 // Read WHO_AM_I, () → uint8_t
    // 0x68 at AD0 = 0; bits 6:1 hold the I²C address.

    float x, y, z;
    sensor.readGyro(x, y, z);                                // Read angular rates, () → x, y, z in °/s
    // 14.375 LSB per °/s, minus the software offset.
    P("rates %s %s %s\n", fmt3(a, sizeof(a), x), fmt3(b, sizeof(b), y), fmt3(c, sizeof(c), z));
    int16_t rx, ry, rz;
    sensor.readRaw(rx, ry, rz);                              // Read raw counts, () → int16_t x3
    P("raw %d %d %d\n", (int)rx, (int)ry, (int)rz);
    P("temperature %s C\n", fmt3(a, sizeof(a), sensor.readTemperature())); // Read temperature, () → °C
    // 35 + (raw + 13200) / 280.
    float t;
    sensor.readAll(t, x, y, z);                              // Read temperature and rates, () → °C, x, y, z
    // One 8-byte burst from TEMP_OUT_H.

    sensor.setSampleRate(100.0f);                            // Set sample rate, (hz) → bool
    // SMPLRT_DIV; false if the rate is unreachable.
    P("sample rate %s Hz\n", fmt3(a, sizeof(a), sensor.getSampleRate())); // Read sample rate, () → Hz
    sensor.setDlpf(42);                                      // Set low-pass bandwidth, (bandwidthHz) → bool
    // 256/188/98/42/20/10/5 Hz; keeps the output rate.
    sensor.setClockSource(1);                                // Set clock source, (source) → bool
    // 0 internal, 1-3 PLL X/Y/Z gyro, 4/5 external.

    sensor.setStandby(false, false, true);                   // Set axis standby, (x, y, z) → void
    // Z gyro in standby.
    sensor.setStandby(false, false, false);
    sensor.sleep();                                          // Enter sleep mode, () → void
    sensor.wake();                                           // Leave sleep mode, () → void
    DELAY(50);

    float ox, oy, oz;
    sensor.calibrate(100, ox, oy, oz);                       // Calibrate, (samples, x, y, z) → bool
    // Keep the sensor still; stores the mean rate as the offset.
    P("offset %s %s %s\n", fmt3(a, sizeof(a), ox), fmt3(b, sizeof(b), oy), fmt3(c, sizeof(c), oz));
    sensor.setOffset(0.0f, 0.0f, 0.0f);                      // Set offset, (x, y, z) → void
    sensor.getOffset(ox, oy, oz);                            // Read offset, () → x, y, z in °/s

    sensor.configureInterrupt(false, false, true, true);     // Configure INT pin, (activeLow, openDrain, latch, anyReadClear) → void
    // Push-pull, active high, latched, any read clears.
    sensor.enableInterrupt(ITG3200Full::SOURCE_DATA_READY);  // Enable source, (source) → bool
    DELAY(10);
    P("status 0x%02X\n", sensor.pollInterrupt());            // Read INT_STATUS, () → uint8_t
    // SOURCE_* mask; the read clears the flags.
    sensor.disableInterrupt(ITG3200Full::SOURCE_DATA_READY); // Disable source, (source) → bool

    sensor.onInterrupt(onData);                              // Subscribe, (callback, intPin) → void
    // Needs an INT pin on the connection or the argument; callback(status).
    DELAY(1000);
    sensor.offInterrupt();                                   // Unsubscribe, () → void

    sensor.reset();                                          // Reset, () → void
    // H_RESET, waits 50 ms, re-applies the defaults.
}
