#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Sgp40.h"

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
    dev_cfg.device_address = SGP40Minimal::ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    SGP40Full sensor(connection);                            // Create SGP40 driver, (connection)
    sensor.init();                                           // Read serial number, () → bool

    // --- Identity and self-test ---
    uint64_t serial = 0;
    sensor.serial_number(serial);                            // Serial number, (serial&) → bool
    printf("serial %04x%08lx\n", (unsigned)(serial >> 32), (unsigned long)(serial & 0xFFFFFFFFUL));
    bool passed = false;
    sensor.self_test(passed);                                // Self-test (320 ms), (passed&) → bool
    printf("self-test %s\n", passed ? "passed" : "failed");

    // --- VOC index monitor ---
    // The Gas Index Algorithm needs one sample per second. The VOC Index stays 0
    // during the 45 s blackout, then settles around 100 in clean indoor air.
    printf("--- default compensation (50 %%RH, 25 C) ---\n");
    for (int second = 0; second < 90; ++second) {
        SGP40Measurement m;
        if (sensor.read(m) && second % 5 == 0) {             // Measure VOC signal, (measurement&) → bool
            printf("%3d s  raw %5u  VOC index %3ld\n", second, (unsigned)m.voc_raw, (long)m.voc_index);
        }
        vTaskDelay(pdMS_TO_TICKS(1000));
    }

    // --- Live compensation ---
    // Feed the values of a humidity sensor (fixed numbers here) for accurate results.
    sensor.set_compensation(40.0f, 22.0f);                   // Store compensation, (humidityRh, temperatureC) → void
    uint16_t raw = 0;
    sensor.read_raw(raw);                                    // Raw signal, (raw&) → bool
    printf("raw with live compensation: %u\n", (unsigned)raw);
    sensor.read_raw(raw, 60.0f, 24.0f);                      // Raw signal with explicit values, (raw&, humidityRh, temperatureC) → bool
    printf("raw with explicit values: %u\n", (unsigned)raw);
    int32_t index = 0;
    sensor.read_voc_index(index);                            // VOC Index, (index&) → bool
    printf("index: %ld\n", (long)index);

    // --- VOC event ---
    // Hold a marker pen or an alcohol wipe near the sensor: the raw signal drops
    // and the VOC Index rises above 100.
    printf("--- VOC event: bring a marker pen near the sensor ---\n");
    for (int second = 0; second < 30; ++second) {
        SGP40Measurement m;
        if (sensor.read(m) && second % 5 == 0) {             // Measure VOC signal, (measurement&) → bool
            printf("%3d s  raw %5u  VOC index %3ld\n", second, (unsigned)m.voc_raw, (long)m.voc_index);
        }
        vTaskDelay(pdMS_TO_TICKS(1000));
    }

    // --- Back to defaults, heater off and on ---
    sensor.clear_compensation();                             // Default compensation, () → void
    sensor.heater_off();                                     // Heater off, () → bool
    vTaskDelay(pdMS_TO_TICKS(2000));
    SGP40Measurement m;
    sensor.read(m);                                          // Measure VOC signal (restarts the hotplate), (measurement&) → bool
    printf("after heater off: raw %u\n", (unsigned)m.voc_raw);

    // --- Algorithm reset ---
    sensor.reset_algorithm();                                // Reset the algorithm, () → void
    printf("--- after reset_algorithm: the blackout restarts (index 0 for 45 s) ---\n");
    for (int second = 0; second < 50; ++second) {
        SGP40Measurement m;
        if (sensor.read(m) && second % 5 == 0) {             // Measure VOC signal, (measurement&) → bool
            printf("%3d s  raw %5u  VOC index %3ld\n", second, (unsigned)m.voc_raw, (long)m.voc_index);
        }
        vTaskDelay(pdMS_TO_TICKS(1000));
    }

    // --- Raw command access ---
    printf("serial word 0 via read_word: 0x%04lx\n", (long)sensor.read_word(0x3682));   // Raw read, (command) → int32_t
    sensor.write_command(0x3615);                            // Raw write, (command, data, len) → bool
    printf("heater switched off via write_command\n");

    // --- Soft reset ---
    // The general-call reset reaches every device on the bus that supports
    // the general call, so it is skipped unless the SGP40 has its own bus.
    const bool dedicatedBus = false;
    if (dedicatedBus) {
        dev_cfg.device_address = 0x00;
        i2c_master_dev_handle_t gcDev;
        i2c_master_bus_add_device(bus, &dev_cfg, &gcDev);
        I2CConnectionESPIDF generalCall(gcDev);
        sensor.soft_reset(generalCall);                      // General-call soft reset, (generalCall) → bool
        printf("soft reset done, algorithm cleared\n");
    } else {
        printf("soft reset skipped (shared bus)\n");
    }
}
