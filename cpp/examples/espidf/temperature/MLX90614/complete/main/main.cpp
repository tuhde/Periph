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
    MLX90614Full sensor(connection, MLX90614Minimal::I2C_ADDRESS, &wakePin); // Create MLX90614 Full driver, (connection, address=0x5A, wakePin=nullptr)
    sensor.init();                                           // No bus access, () → void
    // Calls every method once; EEPROM settings are rewritten with their current values.

    char a[32], b[32];
    P("object %s C\n", fmt3(a, sizeof(a), sensor.readObjectTemperature()));   // Read object temperature, () → °C
    // TOBJ1, 0.02 K per LSB, PEC verified; NAN on error (see lastError())
    P("ambient %s C\n", fmt3(a, sizeof(a), sensor.readAmbientTemperature())); // Read ambient temperature, () → °C
    // TA, die temperature
    float t2 = sensor.readObject2Temperature();              // Read object 2 temperature, () → °C
    // dual-zone parts only; NAN and Error::SINGLE_ZONE otherwise
    if (sensor.lastError() == MLX90614Minimal::Error::OK) P("object 2 %s C\n", fmt3(a, sizeof(a), t2));
    else P("object 2: single-zone part\n");
    P("raw IR1 %ld\n", (long)sensor.readRawIr(1));           // Read raw IR, (channel 1–2) → int32
    // sign-magnitude decoded
    P("RAM 0x06 0x%04X\n", sensor.readRam(0x06));            // Read RAM word, (address 0x00–0x1F) → uint16
    // here TA
    P("EEPROM 0x05 0x%04X\n", sensor.readEeprom(0x05));      // Read EEPROM word, (address 0x00–0x1F) → uint16
    // here CONFIG1

    float eps = sensor.getEmissivity();                      // Read emissivity, () → float
    // EEPROM 0x04 / 65535
    sensor.setEmissivity(eps);                               // Write emissivity, (epsilon 0.1–1.0) → bool
    // erase + write + verify, effective after power cycle
    uint16_t config = sensor.getConfig();                    // Read CONFIG1, () → uint16
    P("config 0x%04X\n", config);
    uint16_t firCode = (config >> 8) & 7;
    sensor.setFilters(firCode >= 4 ? (uint16_t)(128 << (firCode - 4)) : 1024, config & 7); // Set filters, (fir 128–1024, iir 0–7) → bool
    // CONFIG1 bits 10:8 and 2:0 only
    sensor.setGain((config >> 11) & 7);                      // Set gain, (code 0–7) → bool
    // CONFIG1 bits 13:11 only
    uint8_t address = sensor.getAddress();                   // Read slave address, () → uint8
    // EEPROM 0x0E bits 6:0
    sensor.setAddress(address);                              // Write slave address, (address 0x01–0x7F) → bool
    // effective after power cycle
    float toMin = 0, toMax = 0;
    sensor.getRange(toMin, toMax);                           // Read PWM range, (&toMinC, &toMaxC) → bool
    P("range %s..%s C\n", fmt3(a, sizeof(a), toMin), fmt3(b, sizeof(b), toMax));
    sensor.setRange(toMin, toMax);                           // Write PWM range, (toMinC, toMaxC) → bool
    // TOMIN/TOMAX = 100 × (T + 273.15)
    sensor.writeEeprom(0x04, sensor.readEeprom(0x04));       // Write EEPROM word, (address, value) → bool
    // refuses 0x0F, 0x19 and the ID cells

    P("flags 0x%04X\n", sensor.readFlags());                 // Read flags, () → uint16
    // EEBUSY bit 7, EE_DEAD bit 5, INIT bit 4
    uint64_t id = sensor.readId();                           // Read device ID, () → uint64
    // 64 bits from EEPROM 0x1C–0x1F
    P("ID 0x%08lX%08lX\n", (unsigned long)(id >> 32), (unsigned long)(id & 0xFFFFFFFFUL));

    sensor.sleep();                                          // Enter sleep, () → bool
    // command 0xFF + PEC, about 2.5 µA
    DELAY(1000);
    sensor.wake();                                           // Wake, () → bool
    // SDA low 40 ms via wakePin, then 250 ms until valid
    P("object %s C\n", fmt3(a, sizeof(a), sensor.readObjectTemperature()));   // Read object temperature, () → °C
}
