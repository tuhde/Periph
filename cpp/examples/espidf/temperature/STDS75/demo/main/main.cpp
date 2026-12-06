#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "STDS75.h"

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
    dev_cfg.device_address = STDS75Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    // Resolution sweep (9-12 bit, one reading per conversion time), then thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2, OS in interrupt mode.
    // Warm the sensor with a finger to trigger it; then shutdown/wake and the
    // defaults (TOS 80 °C, THYS 75 °C) are restored.
    STDS75Full sensor(connection);                            // Create STDS75 Full driver, (connection)
    sensor.init();                                           // Initialise, () → void

    char a[32], b[32];
    // --- Power-on configuration ---
    P("config 0x%02X\n", sensor.readConfig());               // Read CONF, () → uint8_t
    P("TOS %s C, THYS %s C\n", fmt3(a, sizeof(a), sensor.getTos()), fmt3(b, sizeof(b), sensor.getThys())); // Read TOS, () → °C; Read THYS, () → °C

    // --- One reading per conversion time at 9, 10, 11 and 12 bit ---
    for (uint8_t bits = 9; bits <= 12; ++bits) {
        sensor.setResolution(bits);                          // Set resolution, (bits) → bool
        float wait = sensor.conversionTime();                // Read conversion time, () → s
        DELAY((unsigned)(wait * 1000));
        float t = sensor.readTemperature();                  // Read temperature, () → °C
        P("%d bit  %s C  after %s s\n", (int)sensor.getResolution(), fmt3(a, sizeof(a), t), fmt3(b, sizeof(b), wait)); // Read resolution, () → uint8_t
    }
    P("raw %d\n", (int)sensor.readRaw());                    // Read raw value, () → int16_t
    sensor.setResolution(9);                                 // Set resolution, (bits) → bool
    sensor.setTos(30.0f);                                    // Set TOS, (celsius) → void
    sensor.setThys(28.0f);                                  // Set THYS, (celsius) → void
    sensor.setFaultTolerance(2);                                 // Set fault tolerance, (count) → bool
    sensor.setThermostatMode(true);                                  // Set thermostat mode, (interrupt) → void
    P("TOS %s C, THYS %s C\n", fmt3(a, sizeof(a), sensor.getTos()), fmt3(b, sizeof(b), sensor.getThys())); // Read TOS, () → °C; Read THYS, () → °C
    P("warm the sensor with a finger ...\n");
    for (int i = 0; i < 30; ++i) {
        float t = sensor.readTemperature();                  // Read temperature, () → °C
        bool os = sensor.pollInterrupt();                    // Poll the alert model, () → bool
        P("%s C  OS %s\n", fmt3(a, sizeof(a), t), os ? "ACTIVE" : "inactive");
        DELAY(1000);
    }

    sensor.shutdown();                                       // Shut down, () → void
    P("shutdown %d\n", sensor.isShutdown() ? 1 : 0);         // Read shutdown state, () → bool
    DELAY(2000);
    P("frozen %s C\n", fmt3(a, sizeof(a), sensor.readTemperature())); // Read temperature, () → °C
    sensor.wake();                                           // Wake, () → void
    DELAY(200);
    P("awake %s C\n", fmt3(a, sizeof(a), sensor.readTemperature())); // Read temperature, () → °C

    sensor.writeConfig(0x00);                                // Write CONF, (value) → void
    sensor.setTos(80.0f);                                    // Set TOS, (celsius) → void
    sensor.setThys(75.0f);                                  // Set THYS, (celsius) → void
}
