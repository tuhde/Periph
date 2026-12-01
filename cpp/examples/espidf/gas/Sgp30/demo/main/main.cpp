#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Sgp30.h"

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
    dev_cfg.device_address = SGP30Minimal::ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    SGP30Full sensor(connection);                            // Create SGP30 driver, (connection)
    sensor.init();                                           // Read serial ID, Init_air_quality, () → bool

    // --- Identity and self-test ---
    // The serial ID and feature set identify the part. The self-test is a
    // production test that disturbs the air-quality algorithm, so the
    // algorithm is restarted right after it.
    uint64_t serial = 0;
    sensor.serial_id(serial);                                // Serial ID, (serial&) → bool
    printf("serial %04x%08lx, feature set 0x%04lx\n", (unsigned)(serial >> 32),
        (unsigned long)(serial & 0xFFFFFFFFUL), (long)sensor.feature_set());   // Feature set, () → int32_t
    bool passed = false;
    sensor.self_test(passed);                                // Self-test (220 ms), (passed&) → bool
    printf("self-test %s\n", passed ? "passed" : "failed");
    sensor.init_air_quality();                               // Init_air_quality, () → bool

    // --- Humidity compensation ---
    // The SGP30 wants absolute humidity (g/m³). Without a humidity sensor
    // this demo uses a fixed 50 %RH at 25 °C; with one, feed its values
    // every few seconds.
    float ah = sensor.set_humidity_from_rh(50.0f, 25.0f);    // Humidity from RH and T, (humidityRh, temperatureC) → float g/m³
    printf("absolute humidity %ld.%02ld g/m3\n", (long)ah, (long)(ah * 100) % 100);
    sensor.set_humidity(ah);                                 // Absolute humidity, (absoluteHumidityGM3) → bool

    // --- Air-quality monitor ---
    // The algorithm needs one measurement per second. The first 15 s are the
    // initialisation phase and return fixed 400 ppm / 0 ppb.
    for (int second = 0; second < 60; ++second) {
        SGP30Measurement m;
        if (sensor.read(m) && second % 10 == 0) {            // Measure air quality, (measurement&) → bool
            const char* label = m.tvoc_ppb < 220 ? "good" : m.tvoc_ppb < 660 ? "moderate"
                              : m.tvoc_ppb < 2200 ? "poor" : "unhealthy";
            printf("%2d s  CO2eq %5u ppm  TVOC %5u ppb (%s)\n", second,
                (unsigned)m.co2eq_ppm, (unsigned)m.tvoc_ppb, label);
        }
        vTaskDelay(pdMS_TO_TICKS(1000));
    }
    printf("single values: CO2eq %ld ppm, TVOC %ld ppb\n",
        (long)sensor.read_co2eq(), (long)sensor.read_tvoc());   // CO₂eq, () → int32_t ppm / TVOC, () → int32_t ppb

    // --- Baseline persistence ---
    // The baseline holds what the algorithm learned. Save it regularly (the
    // Sensirion driver integration guide recommends hourly once the sensor
    // has run for 12 h) and restore it after Init_air_quality on the next
    // start-up.
    uint16_t co2eqBase = 0, tvocBase = 0;
    sensor.get_baseline(co2eqBase, tvocBase);                // Baseline, (co2eq&, tvoc&) → bool
    printf("baseline CO2eq 0x%04x, TVOC 0x%04x\n", (unsigned)co2eqBase, (unsigned)tvocBase);
    sensor.set_baseline(co2eqBase, tvocBase);                // Restore baseline, (co2eq, tvoc) → bool

    // --- Raw signals ---
    // H₂ and ethanol signals for verification: ln(c/c_ref) = (s_ref - s_out) / 512.
    uint16_t h2 = 0, ethanol = 0;
    sensor.read_raw(h2, ethanol);                            // Raw signals, (h2&, ethanol&) → bool
    printf("raw H2 %u, ethanol %u\n", (unsigned)h2, (unsigned)ethanol);

    // --- Raw command access ---
    printf("feature set via read_word: 0x%04lx\n", (long)sensor.read_word(0x202F));   // Raw read, (command) → int32_t
    const uint8_t humidityDefault[2] = {0x0B, 0x92};
    sensor.write_command(0x2061, humidityDefault, 2);        // Raw write, (command, data, len) → bool
    printf("humidity reset to the 11.57 g/m3 default\n");

    // --- Soft reset ---
    // The general-call reset reaches every device on the bus that supports
    // the general call, so it is skipped unless the SGP30 has its own bus.
    const bool dedicatedBus = false;
    if (dedicatedBus) {
        dev_cfg.device_address = 0x00;
        i2c_master_dev_handle_t gcDev;
        i2c_master_bus_add_device(bus, &dev_cfg, &gcDev);
        I2CConnectionESPIDF generalCall(gcDev);
        sensor.soft_reset(generalCall);                      // General-call soft reset, (generalCall) → bool
        printf("soft reset done, algorithm restarted\n");
    } else {
        printf("soft reset skipped (shared bus)\n");
    }
}
