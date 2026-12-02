#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Sgp40.h"

#define I2C_NODE DT_NODELABEL(i2c0)

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, SGP40Minimal::ADDRESS);

    SGP40Full sensor(connection);                            // Create SGP40 driver, (connection)
    sensor.init();                                           // Read serial number, () → bool

    // --- Identity and self-test ---
    uint64_t serial = 0;
    sensor.serial_number(serial);                            // Serial number, (serial&) → bool
    printk("serial %04x%08lx\n", (unsigned)(serial >> 32), (unsigned long)(serial & 0xFFFFFFFFUL));
    bool passed = false;
    sensor.self_test(passed);                                // Self-test (320 ms), (passed&) → bool
    printk("self-test %s\n", passed ? "passed" : "failed");

    // --- VOC index monitor ---
    // The Gas Index Algorithm needs one sample per second. The VOC Index stays 0
    // during the 45 s blackout, then settles around 100 in clean indoor air.
    printk("--- default compensation (50 %%RH, 25 C) ---\n");
    for (int second = 0; second < 90; ++second) {
        SGP40Measurement m;
        if (sensor.read(m) && second % 5 == 0) {             // Measure VOC signal, (measurement&) → bool
            printk("%3d s  raw %5u  VOC index %3ld\n", second, (unsigned)m.voc_raw, (long)m.voc_index);
        }
        k_sleep(K_MSEC(1000));
    }

    // --- Live compensation ---
    // Feed the values of a humidity sensor (fixed numbers here) for accurate results.
    sensor.set_compensation(40.0f, 22.0f);                   // Store compensation, (humidityRh, temperatureC) → void
    uint16_t raw = 0;
    sensor.read_raw(raw);                                    // Raw signal, (raw&) → bool
    printk("raw with live compensation: %u\n", (unsigned)raw);
    sensor.read_raw(raw, 60.0f, 24.0f);                      // Raw signal with explicit values, (raw&, humidityRh, temperatureC) → bool
    printk("raw with explicit values: %u\n", (unsigned)raw);
    int32_t index = 0;
    sensor.read_voc_index(index);                            // VOC Index, (index&) → bool
    printk("index: %ld\n", (long)index);

    // --- VOC event ---
    // Hold a marker pen or an alcohol wipe near the sensor: the raw signal drops
    // and the VOC Index rises above 100.
    printk("--- VOC event: bring a marker pen near the sensor ---\n");
    for (int second = 0; second < 30; ++second) {
        SGP40Measurement m;
        if (sensor.read(m) && second % 5 == 0) {             // Measure VOC signal, (measurement&) → bool
            printk("%3d s  raw %5u  VOC index %3ld\n", second, (unsigned)m.voc_raw, (long)m.voc_index);
        }
        k_sleep(K_MSEC(1000));
    }

    // --- Back to defaults, heater off and on ---
    sensor.clear_compensation();                             // Default compensation, () → void
    sensor.heater_off();                                     // Heater off, () → bool
    k_sleep(K_MSEC(2000));
    SGP40Measurement m;
    sensor.read(m);                                          // Measure VOC signal (restarts the hotplate), (measurement&) → bool
    printk("after heater off: raw %u\n", (unsigned)m.voc_raw);

    // --- Algorithm reset ---
    sensor.reset_algorithm();                                // Reset the algorithm, () → void
    printk("--- after reset_algorithm: the blackout restarts (index 0 for 45 s) ---\n");
    for (int second = 0; second < 50; ++second) {
        SGP40Measurement m;
        if (sensor.read(m) && second % 5 == 0) {             // Measure VOC signal, (measurement&) → bool
            printk("%3d s  raw %5u  VOC index %3ld\n", second, (unsigned)m.voc_raw, (long)m.voc_index);
        }
        k_sleep(K_MSEC(1000));
    }

    // --- Raw command access ---
    printk("serial word 0 via read_word: 0x%04lx\n", (long)sensor.read_word(0x3682));   // Raw read, (command) → int32_t
    sensor.write_command(0x3615);                            // Raw write, (command, data, len) → bool
    printk("heater switched off via write_command\n");

    // --- Soft reset ---
    // The general-call reset reaches every device on the bus that supports
    // the general call, so it is skipped unless the SGP40 has its own bus.
    const bool dedicatedBus = false;
    if (dedicatedBus) {
        I2CConnectionZephyr generalCall(i2c_dev, 0x00);
        sensor.soft_reset(generalCall);                      // General-call soft reset, (generalCall) → bool
        printk("soft reset done, algorithm cleared\n");
    } else {
        printk("soft reset skipped (shared bus)\n");
    }
    return 0;
}
