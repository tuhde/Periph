#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include <math.h>
#include "TMP007.h"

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
    dev_cfg.device_address = TMP007Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    // Resolution sweep (9-12 bit, one reading per conversion time), then thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2, OS in interrupt mode.
    // Warm the sensor with a finger to trigger it; then shutdown/wake and the
    // defaults (TOS 80 °C, THYS 75 °C) are restored.
    TMP007Full sensor(connection);                           // Create TMP007 Full driver, (connection)
    sensor.init();                                           // Check the device ID, () → bool

    char a[32], b[32], c[32];
    // --- Four averages (1.01 s), transient correction on ---
    sensor.setConversionRate(2);                             // Set conversion rate, (rate) → bool
    sensor.setTransientCorrection(true);                     // Set transient correction, (enable) → void
    P("conversion time %s s\n", fmt3(a, sizeof(a), sensor.conversionTime())); // Read conversion time, () → s

    // --- Object limits 20..40 C, interrupt mode, object high/low sources only ---
    sensor.setObjectLimits(20.0f, 40.0f);                    // Set object limits, (low, high) → void
    sensor.setDieLimits(-20.0f, 80.0f);                      // Set die limits, (low, high) → void
    sensor.setAlertMode(false);                              // Set alert mode, (comparator) → void
    sensor.enableInterrupt(TMP007Full::SOURCE_OBJECT_HIGH | TMP007Full::SOURCE_OBJECT_LOW); // Enable sources, (source) → bool

    // --- Monitor for 30 s ---
    for (int i = 0; i < 30; ++i) {
        while (!sensor.dataReady()) DELAY(50);               // Read conversion-ready flag, () → bool
        if (!sensor.dataValid()) {                           // Read data validity, () → bool
            P("invalid sample\n");
            continue;
        }
        float obj = sensor.objectTemperature();              // Read object temperature, () → °C
        float die = sensor.dieTemperature();                 // Read die temperature, () → °C
        float volts = sensor.sensorVoltage();                // Read thermopile voltage, () → V
        uint16_t status = sensor.readStatus();               // Read STATUS, () → uint16_t
        P("object %s C  die %s C  %s uV  status 0x%04X\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), die),
          fmt3(c, sizeof(c), volts * 1e6f), status);
        uint16_t flags = sensor.pollInterrupt();             // Poll STATUS, () → uint16_t
        if ((flags | status) & TMP007Full::SOURCE_OBJECT_HIGH) P("ALERT: object above limit, %s C\n", fmt3(a, sizeof(a), obj));
        if ((flags | status) & TMP007Full::SOURCE_OBJECT_LOW) P("ALERT: object below limit, %s C\n", fmt3(a, sizeof(a), obj));
    }

    // --- Comparator mode: 35 C high, 30 C low (hysteresis) ---
    sensor.setObjectLimits(30.0f, 35.0f);
    sensor.setAlertMode(true);                               // Set alert mode, (comparator) → void
    sensor.disableInterrupt(TMP007Full::SOURCE_OBJECT_HIGH | TMP007Full::SOURCE_OBJECT_LOW); // Disable sources, (source) → bool
    P("comparator mode\n");

    // --- Power down, then resume and reset ---
    sensor.powerDown();                                      // Power down, () → void
    DELAY(1000);
    sensor.powerUp();                                        // Power up, () → void
    sensor.reset();                                          // Reset, () → bool
}
