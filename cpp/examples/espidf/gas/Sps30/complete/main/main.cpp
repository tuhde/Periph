#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Sps30.h"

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
    dev_cfg.device_address = SPS30Minimal::ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    SPS30Full sensor(connection);                            // Create SPS30 driver, (connection)
    // The module has the fixed address 0x69; SEL must be tied to GND before power-up.
    sensor.init();                                           // Read article code, start measurement, () → bool
    // Article code as presence check, then Start Measurement (0x0010); the fan starts.

    char text[33];
    char a[16], b[16], c[16], d[16], e[16];
    sensor.article_code(text, sizeof(text));                 // Article code, (buf, len) → bool
    // Pointer 0xD025, up to 32 ASCII characters, CRC-checked, zero terminated.
    P("article code %s\n", text);
    sensor.serial_number(text, sizeof(text));                // Serial number, (buf, len) → bool
    // Pointer 0xD033, up to 32 ASCII characters.
    P("serial number %s\n", text);
    bool ready = false;
    sensor.data_ready(ready);                                // Data-ready flag, (ready&) → bool
    // Pointer 0x0202; set once per second in measurement mode.
    P("data ready %d\n", ready ? 1 : 0);
    SPS30Mass mass;
    if (sensor.read(mass)) {                                 // Mass concentrations, (mass&) → bool µg/m³
        // Polls the data-ready flag every 100 ms (up to 4 s), then reads 0x0300.
        P("PM1.0 %s  PM2.5 %s  PM4.0 %s  PM10 %s ug/m3\n", fix(a, 16, mass.pm1_0, 1), fix(b, 16, mass.pm2_5, 1),
          fix(c, 16, mass.pm4_0, 1), fix(d, 16, mass.pm10, 1));
    }
    SPS30Measurement all;
    if (sensor.read_all(all)) {                              // All ten values, (measurement&) → bool µg/m³, 1/cm³, µm
        // Mass concentrations, number concentrations and the typical particle size.
        P("PM2.5 %s ug/m3  NC10 %s 1/cm3  size %s um\n", fix(a, 16, all.pm2_5, 1), fix(b, 16, all.nc10, 1),
          fix(c, 16, all.typical_size_um, 2));
    }
    SPS30NumberConcentration n;
    if (sensor.read_number_concentration(n)) {               // Number concentrations, (bins&) → bool 1/cm³
        // Cumulative bins from 0.3 µm up to 0.5, 1.0, 2.5, 4.0 and 10 µm.
        P("per cm3: %s %s %s %s %s\n", fix(a, 16, n.nc0_5, 1), fix(b, 16, n.nc1_0, 1), fix(c, 16, n.nc2_5, 1),
          fix(d, 16, n.nc4_0, 1), fix(e, 16, n.nc10, 1));
    }
    uint32_t interval = 0;
    sensor.get_cleaning_interval(interval);                  // Auto-cleaning interval, (seconds&) → bool s
    // Pointer 0x8004; default 604800 s (7 days), 0 = disabled.
    P("cleaning interval %lu s\n", (unsigned long)interval);
    sensor.set_cleaning_interval(604800);                    // Set auto-cleaning interval, (seconds) → bool
    // Stored permanently in non-volatile memory; call rarely.
    sensor.start_fan_cleaning();                             // Manual fan cleaning, () → bool
    // Pointer 0x5607, measurement mode only; blocks for the 10 s cleaning.
    P("raw word 0x%04lx\n", (unsigned long)sensor.read_word(0x0202));   // Raw read, (pointer) → int32_t
    // Sets the pointer and reads one CRC-checked word (-1 on failure).
    sensor.write_command(0x0104);                            // Raw write, (pointer, data=nullptr, len=0) → bool
    // Pointer plus data words; the driver appends a CRC to every word (here: Stop Measurement).
    sensor.start();                                          // Start measurement, () → bool
    // Pointer 0x0010 with argument 0x03 0x00; the fan starts.
    sensor.stop();                                           // Stop measurement, () → bool
    // Pointer 0x0104; back to Idle mode (fan off, < 8 mA).
    sensor.reset();                                          // Software reset, () → bool
    // Pointer 0xD304, waits 100 ms; the module comes back in Idle mode.
    P("last error %d\n", sensor.last_error());              // Reason of the last failure, () → int
    // 0 = none, otherwise one of the ERR_* values.
}
