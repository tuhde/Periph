#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "MLX90614.h"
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
    dev_cfg.device_address = MLX90614Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    OutputPinESPIDF wakePin(GPIO_NUM_4);                     // GPIO 4, wired to SDA through 1 kΩ
    wakePin.set(true);
    // Non-contact thermometer: ID and flags, 30 s of object/ambient readings
    // (aim at a hot cup, a hand and a wall), emissivity 1.0 → 0.95 and back
    // (effective after a power cycle), filter configuration, sleep and wake.
    MLX90614Full sensor(connection, MLX90614Minimal::I2C_ADDRESS, &wakePin); // Create MLX90614 Full driver, (connection, address=0x5A, wakePin=nullptr)
    sensor.init();                                           // No bus access, () → void

    char a[32], b[32];
    uint64_t id = sensor.readId();                           // Read device ID, () → uint64
    P("ID 0x%08lX%08lX\n", (unsigned long)(id >> 32), (unsigned long)(id & 0xFFFFFFFFUL));
    P("flags 0x%04X\n", sensor.readFlags());                 // Read flags, () → uint16
    P("address 0x%02X\n", sensor.getAddress());              // Read slave address, () → uint8
    float toMin = 0, toMax = 0;
    sensor.getRange(toMin, toMax);                           // Read PWM range, (&toMinC, &toMaxC) → bool
    P("range %s..%s C\n", fmt3(a, sizeof(a), toMin), fmt3(b, sizeof(b), toMax));

    for (int i = 0; i < 30; ++i) {
        float obj = sensor.readObjectTemperature();          // Read object temperature, () → °C
        float amb = sensor.readAmbientTemperature();         // Read ambient temperature, () → °C
        long raw = (long)sensor.readRawIr(1);                // Read raw IR, (channel 1–2) → int32
        P("obj %s C / amb %s C  raw IR1 %ld\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), amb), raw);
        DELAY(1000);
    }
    float t2 = sensor.readObject2Temperature();              // Read object 2 temperature, () → °C
    if (sensor.lastError() == MLX90614Minimal::Error::OK) P("object 2 %s C\n", fmt3(a, sizeof(a), t2));
    else P("single-zone part: no object 2\n");
    P("TA word 0x%04X\n", sensor.readRam(0x06));             // Read RAM word, (address 0x00–0x1F) → uint16

    float original = sensor.getEmissivity();                 // Read emissivity, () → float
    P("emissivity %s\n", fmt3(a, sizeof(a), original));
    sensor.setEmissivity(0.95f);                             // Write emissivity, (epsilon 0.1–1.0) → bool
    P("emissivity now %s (EEPROM 0x%04X)\n", fmt3(a, sizeof(a), sensor.getEmissivity()), sensor.readEeprom(0x04)); // Read EEPROM word, (address 0x00–0x1F) → uint16
    sensor.setEmissivity(original);                          // Write emissivity, (epsilon 0.1–1.0) → bool
    P("emissivity restored %s\n", fmt3(a, sizeof(a), sensor.getEmissivity()));

    uint16_t config = sensor.getConfig();                    // Read CONFIG1, () → uint16
    uint16_t firCode = (config >> 8) & 7;
    P("CONFIG1 0x%04X: IIR code %u, FIR code %u, gain code %u\n", config, config & 7, firCode, (config >> 11) & 7);
    sensor.setFilters(firCode >= 4 ? (uint16_t)(128 << (firCode - 4)) : 1024, config & 7); // Set filters, (fir 128–1024, iir 0–7) → bool
    sensor.setGain((config >> 11) & 7);                      // Set gain, (code 0–7) → bool

    sensor.sleep();                                          // Enter sleep, () → bool
    P("sleeping ...\n");
    DELAY(3000);
    sensor.wake();                                           // Wake, () → bool
    P("awake: obj %s C\n", fmt3(a, sizeof(a), sensor.readObjectTemperature())); // Read object temperature, () → °C
}
