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

    STDS75Full sensor(connection);                            // Create STDS75 Full driver, (connection)
    sensor.init();                                           // Initialise, () → void
    // Reads CONF once into a shadow copy; later changes are read-modify-write on it.

    char a[32];
    float t = sensor.readTemperature();                      // Read temperature, () → °C
    // TEMP register, two's-complement word / 256.
    P("temperature %s C\n", fmt3(a, sizeof(a), t));
    P("raw %d\n", (int)sensor.readRaw());                    // Read raw count, () → int16_t
    // Signed 16-bit value; temperature = raw / 256 °C.

    P("config 0x%02X\n", sensor.readConfig());               // Read CONF, () → uint8_t
    // Reset value 0x00; also refreshes the shadow copy.
    sensor.writeConfig(0x00);                                // Write CONF, (value) → void
    // Bits 7:5 are reserved and forced to 0.

    sensor.setTos(30.0f);                                    // Set TOS, (celsius) → void
    // Rounded to 0.0625 °C, clamped to -55..+125 °C.
    sensor.setThys(28.0f);                                  // Set THYS, (celsius) → void
    // Same 9-bit coding as TOS.
    P("TOS %s C\n", fmt3(a, sizeof(a), sensor.getTos()));    // Read TOS, () → °C
    // 12 bits in bits 15:4, 0.0625 °C per LSB.
    P("THYS %s C\n", fmt3(a, sizeof(a), sensor.getThys())); // Read THYS, () → °C
    // 12 bits in bits 15:4, 0.0625 °C per LSB.

    sensor.setResolution(12);                                // Set resolution, (bits) → bool
    // RC1:RC0, 9..12 bits (LSB 0.5 .. 0.0625 °C)
    P("resolution %d\n", (int)sensor.getResolution());       // Read resolution, () → uint8_t
    P("conversion time %s s\n", fmt3(a, sizeof(a), sensor.conversionTime())); // Read conversion time, () → s
    // 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 / 12 bit
    sensor.setResolution(9);                                 // Set resolution, (bits) → bool

    sensor.setFaultTolerance(2);                                 // Set fault tolerance, (count) → bool
    // 1, 2, 4 or 6 consecutive conversions; false for other counts.
    sensor.setPolarity(false);                             // Set OS/INT polarity, (activeHigh) → void
    // POL bit; false = active low (default).
    sensor.setThermostatMode(true);                                  // Set thermostat mode, (interrupt) → void
    // M bit; true = interrupt mode, cleared by any register read.

    sensor.shutdown();                                       // Shut down, () → void
    // SD bit; TEMP keeps its last value, I2C stays active.
    P("shutdown %d\n", sensor.isShutdown() ? 1 : 0);         // Read shutdown state, () → bool
    // CONF bit 0.
    sensor.wake();                                           // Wake, () → void
    // The next conversion result is ready after one conversion time.
    DELAY(200);

    auto onOs = [](float c) { char b[32]; P("OS at %s C\n", fmt3(b, sizeof(b), c)); };
    sensor.onInterrupt(onOs);                                // Subscribe to OS/INT edges, (callback, intPin=nullptr) → void
    // Needs an InputPin on the OS output (connection.intPin() or the intPin argument).
    P("OS active %d\n", sensor.pollInterrupt() ? 1 : 0);     // Poll the alert model, () → bool
    // Reads TEMP (resets an interrupt-mode OS), then TOS and THYS.
    sensor.offInterrupt();                                   // Unsubscribe, () → void

    sensor.writeConfig(0x00);                                // Write CONF, (value) → void
    // Back to the power-on default.
    sensor.setTos(80.0f);                                    // Set TOS, (celsius) → void
    sensor.setThys(75.0f);                                  // Set THYS, (celsius) → void
}
