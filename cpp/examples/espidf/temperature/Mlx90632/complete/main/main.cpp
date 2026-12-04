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

    const bool WRITE_EEPROM = false;    // set true to rewrite the refresh rate (limited EEPROM write cycles)
    const bool EXTENDED_RANGE = false;  // set true on a medical-version part to try the extended range

    Mlx90632Full sensor(connection);                         // Create MLX90632 Full driver, (connection with 2-byte register address)
    sensor.init();                                           // Read calibration, () → bool
                                                             // waits for eeprom_busy = 0, sets brown_out
    char a[32], b[32];
    float obj, amb;

    P("product code 0x%04X\n", sensor.productCode());        // Read product code, () → uint16_t
                                                             // EE_PRODUCT_CODE 0x2409: version and FOV
    uint16_t id[3];
    sensor.chipId(id);                                       // Read chip ID, (id[3]) → bool
                                                             // 0x2405–0x2407
    P("chip ID %04X %04X %04X\n", id[0], id[1], id[2]);

    sensor.read(obj, amb);                                   // Read temperatures, (objectC&, ambientC&) → bool
                                                             // waits for new_data, clears it afterwards
    P("object %s C  ambient %s C\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), amb));
    P("object %s C\n", fmt3(a, sizeof(a), sensor.readObject()));   // Read object temperature, () → °C
                                                             // still reads the full RAM set
    P("ambient %s C\n", fmt3(a, sizeof(a), sensor.readAmbient())); // Read ambient temperature, () → °C
                                                             // sensor package temperature
    int16_t raw[9];
    uint8_t n = sensor.readRaw(raw);                         // Read raw RAM words, (out[9]) → count
                                                             // RAM_4–RAM_9 (RAM_52–RAM_60 in extended range)
    for (uint8_t i = 0; i < n; i++) P("raw[%u] %d\n", (unsigned)i, (int)raw[i]);
    P("new data %d\n", (int)sensor.newData());               // Read new_data flag, () → bool
                                                             // REG_STATUS bit 0
    sensor.clearNewData();                                   // Clear new_data, () → bool
                                                             // read-modify-write of REG_STATUS
    P("cycle position %u\n", (unsigned)sensor.cyclePosition());  // Read cycle position, () → uint8_t
                                                             // REG_STATUS[6:2], 1 or 2

    sensor.setEmissivity(0.95f);                             // Set emissivity, (epsilon) → bool
                                                             // 0.1–1.0, driver-side only
    P("emissivity %s\n", fmt3(a, sizeof(a), sensor.getEmissivity()));  // Read emissivity, () → float
    P("object at 0.95 %s C\n", fmt3(a, sizeof(a), sensor.readObject()));  // Read object temperature, () → °C
    sensor.setEmissivity(1.0f);                              // Set emissivity, (epsilon) → bool

    sensor.setMode(Mlx90632Mode::STEP);                      // Set mode, (mode) → bool
                                                             // HALT, SLEEP_STEP, STEP, CONTINUOUS
    sensor.measureOnce(obj, amb);                            // Step measurement, (objectC&, ambientC&) → bool
                                                             // two soc triggers so both table halves are fresh
    P("step: object %s C  ambient %s C\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), amb));
    sensor.setMode(Mlx90632Mode::CONTINUOUS);                // Set mode, (mode) → bool

    P("refresh rate %s Hz\n", fmt3(a, sizeof(a), sensor.getRefreshRate()));  // Read refresh rate, () → Hz
                                                             // EE_MEAS_1 bits 10:8
    if (WRITE_EEPROM) {
        sensor.setRefreshRate(2.0f, true);                   // Write refresh rate, (hertz, allowEepromWrite) → bool
                                                             // 0.5–64 Hz, EEPROM erase + write in halt mode
    }
    if (EXTENDED_RANGE) {
        sensor.setMeasurementType(true);                     // Select measurement type, (extended) → bool
                                                             // reset, halt, meas_select 0x11, mode restored
        sensor.read(obj, amb);                               // Read temperatures, (objectC&, ambientC&) → bool
        P("extended object %s C\n", fmt3(a, sizeof(a), obj));
        sensor.setMeasurementType(false);                    // Select measurement type, (extended) → bool
    }

    uint16_t control = sensor.readRegister(0x3001);          // Read register, (address) → uint16_t
                                                             // raw 16-bit word, here REG_CONTROL
    P("REG_CONTROL 0x%04X\n", control);
    sensor.writeRegister(0x3001, control);                   // Write register, (address, value) → bool
                                                             // EEPROM region 0x2400–0x24FF refused

    sensor.softReset();                                      // Soft reset, () → bool
                                                             // 0x3005 ← 0x0006, then re-initialise
    P("after reset %s C\n", fmt3(a, sizeof(a), sensor.readObject()));  // Read object temperature, () → °C
    if (sensor.lastError() != Mlx90632Minimal::Error::OK)    // Last error, () → Error
        P("error %d\n", (int)sensor.lastError());
}
