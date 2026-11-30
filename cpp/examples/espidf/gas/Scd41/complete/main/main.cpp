#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Scd41.h"

#define I2C_SDA  21
#define I2C_SCL  22
#define SCD41_ADDR 0x62

#define P(...) printf(__VA_ARGS__)
#define DELAY(ms) vTaskDelay(pdMS_TO_TICKS(ms))

// Formats v with `dec` decimals (0–2) using integers only (no %f on AVR / printk).
static const char* fix(char* buf, size_t n, float v, int dec) {
    long scale = dec == 2 ? 100 : dec == 1 ? 10 : 1;
    long x = (long)(v * scale + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    if (dec == 0) snprintf(buf, n, "%s%ld", sign, x);
    else snprintf(buf, n, dec == 2 ? "%s%ld.%02ld" : "%s%ld.%01ld", sign, x / scale, x % scale);
    return buf;
}

static void print_measurement(const SCD41Measurement& m) {
    char c[24], t[24], h[24];
    P("CO2 %s ppm  %s C  %s %%RH\n", fix(c, 24, m.co2_ppm, 0), fix(t, 24, m.temperature_c, 2),
      fix(h, 24, m.humidity_rh, 1));
}

extern "C" void app_main(void) {
    i2c_master_bus_config_t bus_cfg = {};
    bus_cfg.i2c_port = I2C_NUM_0;
    bus_cfg.sda_io_num = static_cast<gpio_num_t>(I2C_SDA);
    bus_cfg.scl_io_num = static_cast<gpio_num_t>(I2C_SCL);
    bus_cfg.clk_source = I2C_CLK_SRC_DEFAULT;
    bus_cfg.glitch_ignore_cnt = 7;
    bus_cfg.flags.enable_internal_pullup = true;
    i2c_master_bus_handle_t bus;
    i2c_new_master_bus(&bus_cfg, &bus);

    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = SCD41_ADDR;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    SCD41Full sensor(connection);                                  // Create SCD41 driver, (connection) → void
    // No bus access yet; fixed address 0x62, keep the bus at ≤ 100 kHz.
    sensor.init();                                                 // Stop, read serial, start periodic, () → bool
    // Stops a measurement left running (500 ms), then starts the 5 s periodic mode.
    uint64_t serial = 0;
    sensor.serial_number(serial);                                  // Serial number, (serial&) → bool
    // Command 0x3682; idle only, so the driver stops and restarts the measurement.
    P("serial %04lX%08lX\n", (unsigned long)(serial >> 32), (unsigned long)(serial & 0xFFFFFFFFu));

    SCD41Measurement m;
    char x[24];
    if (sensor.read(m)) print_measurement(m);                      // Next sample, (measurement&) → bool
    // Polls the data-ready status every 100 ms (up to 6 s), then reads 9 bytes with three CRCs.
    P("CO2 %s ppm\n", fix(x, 24, sensor.read_co2(), 0));           // CO₂ of a fresh sample, () → float ppm
    // Each single-value call waits for its own sample (5 s); NAN on failure.
    P("%s C\n", fix(x, 24, sensor.read_temperature(), 2));         // Temperature of a fresh sample, () → float °C
    // The temperature offset has already been subtracted.
    P("%s %%RH\n", fix(x, 24, sensor.read_humidity(), 1));         // Humidity of a fresh sample, () → float %RH
    // Compensated for the temperature offset.
    bool ready = false;
    sensor.data_ready(ready);                                      // New sample available, (ready&) → bool
    // Command 0xE4B8; usually false right after a read.
    P("data ready %d\n", ready);
    for (int i = 0; i < 60 && sensor.data_ready(ready) && !ready; i++) DELAY(100);
    if (sensor.read_measurement(m)) print_measurement(m);          // Sample without waiting, (measurement&) → bool
    // Call after data_ready(); each sample can be read only once.

    sensor.set_temperature_offset(4.0f);                           // Temperature offset, (kelvin 0–175) → bool
    // Idle only: stops (500 ms, the pending sample is lost), writes, restarts.
    P("offset %s K\n", fix(x, 24, sensor.get_temperature_offset(), 2));  // Temperature offset, () → float K
    // About 4.00 (65536/175 steps).
    sensor.set_altitude(250);                                      // Sensor altitude, (metres) → bool
    // Pressure compensation from the altitude.
    P("altitude %ld m\n", (long)sensor.get_altitude());           // Sensor altitude, () → int32_t m
    // 250.
    sensor.set_ambient_pressure(101325);                           // Ambient pressure, (pressurePa) → bool
    // Sent as 1013 hPa; allowed during measurement, overrides the altitude until reinit().
    sensor.set_auto_calibration(true);                             // Automatic self-calibration, (enabled) → bool
    // ASC is on by default and needs fresh air (≈ 400 ppm) once a week.
    bool asc = false;
    sensor.get_auto_calibration(asc);                              // Automatic self-calibration, (enabled&) → bool
    // true.
    P("ASC %d\n", asc);
    // int32_t correction; sensor.force_recalibration(420, correction);  // Forced recalibration, (ppm, correction&) → bool
    // Only after > 3 minutes in a known, homogeneous concentration.
    // sensor.persist_settings();                                  // Store settings in the EEPROM, () → bool
    // At least 2000 write cycles; use sparingly.
    // sensor.factory_reset();                                     // Factory reset, () → bool
    // Erases the stored settings and the calibration history.

    sensor.stop_periodic();                                        // Stop measuring, () → bool
    // Command 0x3F86, waits 500 ms.
    if (sensor.measure_single_shot(m)) print_measurement(m);       // Single-shot measurement, (measurement&) → bool
    // Command 0x219D in idle mode, blocks 5 s; discard the first two after power-up.
    float shotT = 0.0f, shotRh = 0.0f;
    if (sensor.measure_single_shot_rht_only(shotT, shotRh))        // Single-shot T/RH only, (temperatureC&, humidityRh&) → bool
        print_measurement({0.0f, shotT, shotRh});
    // Command 0x2196, blocks 50 ms; CO₂ is not measured (printed as 0).
    sensor.start_low_power_periodic();                             // Low-power periodic mode, () → bool
    // A sample about every 30 s; read() then waits up to 35 s.
    if (sensor.read(m)) print_measurement(m);                      // Next sample, (measurement&) → bool
    // First low-power sample.
    sensor.start_periodic();                                       // Standard periodic mode, () → bool
    // Stops the low-power mode first, then a sample every 5 s.
    bool ok = false;
    sensor.self_test(ok);                                          // Self test, (ok&) → bool
    // Blocks 10 s; ok is true when no malfunction was detected.
    P("self test %d\n", ok);
    P("raw 0x%04lX\n", (long)sensor.read_word(0xE4B8));            // Raw read, (command) → int32_t
    // Writes the command, waits 1 ms, reads one word and checks its CRC.
    sensor.write_word(0xE000, 1013);                               // Raw write, (command, value) → bool
    // Appends the argument and its CRC; no idle handling.
    sensor.reinit();                                               // Reload settings from the EEPROM, () → bool
    // Unsaved settings (offset, altitude, pressure) are discarded.
    if (sensor.read(m)) print_measurement(m);                      // Next sample, (measurement&) → bool
    // First sample after the reinit.
    P("done (error %d)\n", sensor.last_error());                  // Reason of the last failure, () → int
    // 0 when the last call succeeded.
}
