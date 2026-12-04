#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Mlx90632.h"
#include "OutputPinPicoSDK.h"

#define P(...) printf(__VA_ARGS__)
#define DELAY(ms) sleep_ms(ms)

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
}

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 400 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, Mlx90632Minimal::I2C_ADDRESS, nullptr, nullptr, 2);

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
    return 0;
}
