#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Mlx90632.h"
#include "OutputPinESPIDF.h"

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
    dev_cfg.device_address = Mlx90632Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev, nullptr, nullptr, 2);

    // Contactless thermometer: IDs, 20 s of readings, emissivity, step mode,
    // raw data and a reset. The extended range and the EEPROM refresh-rate
    // write are skipped (they alter the EEPROM / the measurement table).
    Mlx90632Full sensor(connection);                         // Create MLX90632 Full driver, (connection with 2-byte register address)
    sensor.init();                                           // Read calibration, () → bool
    char a[32], b[32];
    float obj, amb;

    // --- Identify the sensor ---
    P("product code 0x%04X\n", sensor.productCode());        // Read product code, () → uint16_t
    uint16_t id[3];
    sensor.chipId(id);                                       // Read chip ID, (id[3]) → bool
    P("chip ID %04X %04X %04X\n", id[0], id[1], id[2]);
    P("refresh rate %s Hz\n", fmt3(a, sizeof(a), sensor.getRefreshRate()));  // Read refresh rate, () → Hz

    // --- Thermometer: 20 s, one reading per second ---
    for (int i = 0; i < 20; ++i) {
        if (sensor.read(obj, amb))                           // Read temperatures, (objectC&, ambientC&) → bool
            P("object %s C  ambient %s C\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), amb));
        DELAY(1000);
    }

    // --- Emissivity: 1.0 → 0.95 raises the computed object temperature ---
    float before = sensor.readObject();                      // Read object temperature, () → °C
    sensor.setEmissivity(0.95f);                             // Set emissivity, (epsilon) → bool
    float after = sensor.readObject();                       // Read object temperature, () → °C
    P("emissivity %s: %s C -> ", fmt3(a, sizeof(a), sensor.getEmissivity()), fmt3(b, sizeof(b), before));  // Read emissivity, () → float
    P("%s C\n", fmt3(a, sizeof(a), after));
    sensor.setEmissivity(1.0f);                              // Set emissivity, (epsilon) → bool

    // --- Step mode: one measurement on demand ---
    sensor.setMode(Mlx90632Mode::STEP);                      // Set mode, (mode) → bool
    if (sensor.measureOnce(obj, amb))                        // Step measurement, (objectC&, ambientC&) → bool
        P("step: object %s C  ambient %s C\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), amb));
    sensor.setMode(Mlx90632Mode::CONTINUOUS);                // Set mode, (mode) → bool

    // --- Raw data ---
    P("ambient only %s C\n", fmt3(a, sizeof(a), sensor.readAmbient()));  // Read ambient temperature, () → °C
    P("new data %d\n", (int)sensor.newData());               // Read new_data flag, () → bool
    sensor.clearNewData();                                   // Clear new_data, () → bool
    int16_t raw[9];
    uint8_t n = sensor.readRaw(raw);                         // Read raw RAM words, (out[9]) → count
    for (uint8_t i = 0; i < n; i++) P("RAM_%u %d\n", (unsigned)(i + 4), (int)raw[i]);
    P("cycle position %u\n", (unsigned)sensor.cyclePosition());  // Read cycle position, () → uint8_t
    uint16_t status = sensor.readRegister(0x3FFF);           // Read register, (address) → uint16_t
    P("REG_STATUS 0x%04X\n", status);
    sensor.writeRegister(0x3FFF, (uint16_t)(status & ~1u));  // Write register, (address, value) → bool

    // --- Skipped: they alter the EEPROM / the measurement table ---
    // sensor.setMeasurementType(true);                      // Select measurement type, (extended) → bool (medical version only)
    // sensor.setRefreshRate(4.0f, true);                    // Write refresh rate, (hertz, allowEepromWrite) → bool

    sensor.softReset();                                      // Soft reset, () → bool
    P("after reset: object %s C\n", fmt3(a, sizeof(a), sensor.readObject()));  // Read object temperature, () → °C
}
