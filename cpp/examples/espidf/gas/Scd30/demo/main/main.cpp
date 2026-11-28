#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Scd30.h"

#define I2C_SDA  21
#define I2C_SCL  22
#define SCD30_ADDR 0x61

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

static void print_measurement(const SCD30Measurement& m) {
    char c[24], t[24], h[24];
    P("CO2 %s ppm  %s C  %s %%RH\n", fix(c, 24, m.co2_ppm, 0), fix(t, 24, m.temperature_c, 2),
      fix(h, 24, m.humidity_rh, 1));
}

static const char* classify(float co2) {
    if (co2 < 1000.0f) return "good";
    if (co2 <= 1500.0f) return "moderate";
    return "poor";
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
    dev_cfg.device_address = SCD30_ADDR;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    SCD30Full sensor(connection);                                  // Create SCD30 driver, (connection) → void
    sensor.init();                                                 // Read firmware/interval, start measuring, () → bool
    char x[24], y[24];
    SCD30Measurement m;

    /* --- Identity and settings ---
     * All settings live in the module's non-volatile memory; the driver does
     * not rewrite them on start-up, so this shows what earlier sessions left. */
    uint8_t major = 0, minor = 0;
    sensor.firmware_version(major, minor);                         // Firmware version, (major&, minor&) → bool
    bool asc = false;
    sensor.get_auto_calibration(asc);                              // ASC, (enabled&) → bool
    P("firmware %u.%u, interval %ld s, ASC %d, FRC %ld ppm, offset %s K, altitude %ld m\n", major, minor,
      (long)sensor.get_interval(), asc, (long)sensor.get_forced_calibration(),  // Measurement interval, () → int32_t s / FRC reference, () → int32_t ppm
      fix(x, 24, sensor.get_temperature_offset(), 2), (long)sensor.get_altitude());  // Temperature offset, () → float K / Altitude, () → int32_t m

    /* --- Room air-quality monitor ---
     * Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
     * 1500 ppm it should be ventilated. A sample arrives every 2 s (15 × 2 s). */
    for (int i = 0; i < 15; i++) {
        if (sensor.read(m))                                        // Next sample, (measurement&) → bool
            P("CO2 %s ppm (%s)  %s C  %s %%RH\n", fix(x, 24, m.co2_ppm, 0), classify(m.co2_ppm),
              fix(y, 24, m.temperature_c, 2), fix(x, 24, m.humidity_rh, 1));
    }

    /* --- Self-heating compensation ---
     * The module warms itself by a few kelvin. The offset is subtracted from the
     * temperature, and the humidity is recomputed for the corrected temperature. */
    sensor.read(m);                                                // Next sample, (measurement&) → bool
    float oldOffset = sensor.get_temperature_offset();             // Temperature offset, () → float K
    sensor.set_temperature_offset(oldOffset + 2.0f);               // Temperature offset, (kelvin) → bool
    DELAY(4000);
    P("offset +2 K: %s C -> ", fix(x, 24, m.temperature_c, 2));
    P("%s C, ", fix(x, 24, sensor.read_temperature(), 2));         // Temperature of a fresh sample, () → float °C
    P("%s %%RH -> ", fix(x, 24, m.humidity_rh, 1));
    P("%s %%RH\n", fix(x, 24, sensor.read_humidity(), 1));         // Humidity of a fresh sample, () → float %RH
    sensor.set_temperature_offset(oldOffset);                      // Temperature offset, (kelvin) → bool

    /* --- Altitude and pressure compensation ---
     * CO₂ absorption depends on the air density. Give the altitude once, or the
     * current ambient pressure (in pascals) with every start. */
    int32_t oldAltitude = sensor.get_altitude();                   // Altitude compensation, () → int32_t m
    sensor.set_altitude(500);                                      // Altitude compensation, (metres) → bool
    P("altitude 500 m: CO2 %s ppm\n", fix(x, 24, sensor.read_co2(), 0));      // CO₂ of a fresh sample, () → float ppm
    sensor.start(95000);                                           // Start measuring, (pressurePa) → bool
    P("pressure 95000 Pa: CO2 %s ppm\n", fix(x, 24, sensor.read_co2(), 0));   // CO₂ of a fresh sample, () → float ppm
    sensor.start();                                                // Start measuring, (pressurePa=0) → bool
    if (oldAltitude >= 0) sensor.set_altitude((uint16_t)oldAltitude);  // Altitude compensation, (metres) → bool

    /* --- Automatic self-calibration ---
     * ASC learns the 400 ppm baseline from the lowest readings of the past days;
     * the sensor must see fresh air at least once a week. */
    sensor.set_auto_calibration(true);                             // ASC, (enabled) → bool
    bool ascNow = false;
    sensor.get_auto_calibration(ascNow);                           // ASC, (enabled&) → bool
    P("ASC on: %d\n", ascNow);
    sensor.set_auto_calibration(asc);                              // ASC, (enabled) → bool

    /* --- Data-ready, stop and start --- */
    bool ready = false;
    sensor.data_ready(ready);                                      // New sample available, (ready&) → bool
    P("data ready: %d\n", ready);
    sensor.stop();                                                 // Stop measuring, () → bool
    DELAY(3000);
    sensor.data_ready(ready);                                      // New sample available, (ready&) → bool
    P("stopped, data ready: %d\n", ready);
    sensor.start();                                                // Start measuring, (pressurePa=0) → bool
    for (int i = 0; i < 40 && sensor.data_ready(ready) && !ready; i++) DELAY(100);  // New sample available, (ready&) → bool
    if (sensor.read_measurement(m)) {                              // Current sample without waiting, (measurement&) → bool
        P("restarted: ");
        print_measurement(m);
    }

    /* --- Slower interval ---
     * A longer interval saves power; read() waits up to the interval plus 1 s. */
    sensor.set_interval(5);                                        // Measurement interval, (seconds) → bool
    P("interval %ld s: CO2 %s ppm\n", (long)sensor.get_interval(),  // Measurement interval, () → int32_t s
      fix(x, 24, sensor.read_co2(), 0));                           // CO₂ of a fresh sample, () → float ppm
    sensor.set_interval(2);                                        // Measurement interval, (seconds) → bool

    /* --- Forced recalibration ---
     * FRC sets the current reading to a known reference concentration. Only do
     * this with the sensor in reference gas (or fresh outdoor air) for at least
     * 2 minutes; it is skipped here. */
    const bool referenceGas = false;
    if (referenceGas) sensor.set_forced_calibration(420);         // Forced recalibration, (ppm 400–2000) → bool
    P("FRC reference %ld ppm (skipped)\n", (long)sensor.get_forced_calibration());  // FRC reference, () → int32_t ppm

    /* --- Raw commands and reset --- */
    int32_t raw = sensor.read_word(0x4600);                        // Raw read, (command) → int32_t
    P("raw interval word: %ld\n", (long)raw);
    if (raw >= 0) sensor.write_word(0x4600, (uint16_t)raw);        // Raw write, (command, value) → bool
    sensor.soft_reset();                                           // Soft reset, () → bool
    if (sensor.read(m)) {                                          // Next sample, (measurement&) → bool
        P("after reset: ");
        print_measurement(m);
    }
}
