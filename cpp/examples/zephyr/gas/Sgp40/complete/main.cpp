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
    // The sensor has the fixed address 0x59 (no ID register; the serial number is the presence check).
    sensor.init();                                           // Read serial number, () → bool
    // No measurement is started; the hotplate starts with the first read.

    uint64_t serial = 0;
    sensor.serial_number(serial);                            // Serial number, (serial&) → bool
    // Command 0x3682, three CRC-checked words.
    printk("serial %04x%08lx\n", (unsigned)(serial >> 32), (unsigned long)(serial & 0xFFFFFFFFUL));
    bool passed = false;
    sensor.self_test(passed);                                // Self-test, (passed&) → bool
    // Command 0x280E, 320 ms; true if the result byte is 0xD4.
    printk("self-test %s\n", passed ? "passed" : "failed");

    SGP40Measurement m;
    sensor.read(m);                                          // Measure VOC signal, (measurement&) → bool
    // Command 0x260F with the stored compensation (default 50 %RH / 25 °C), waits 30 ms; call once per second.
    printk("raw %u  VOC index %ld\n", (unsigned)m.voc_raw, (long)m.voc_index);
    uint16_t raw = 0;
    sensor.read_raw(raw);                                    // Raw signal, (raw&) → bool
    // One SRAW_VOC measurement; the Gas Index Algorithm is not advanced.
    sensor.read_raw(raw, 45.0f, 22.5f);                      // Raw signal with live compensation, (raw&, humidityRh, temperatureC) → bool
    // Humidity and temperature are converted to ticks with CRC.
    printk("raw %u\n", (unsigned)raw);
    int32_t index = 0;
    sensor.read_voc_index(index);                            // VOC Index, (index&) → bool
    // One raw measurement followed by the Gas Index Algorithm; 0 during the initial blackout.
    sensor.read_voc_index(index, 45.0f, 22.5f);              // VOC Index with live compensation, (index&, humidityRh, temperatureC) → bool
    printk("VOC index %ld\n", (long)index);
    sensor.set_compensation(45.0f, 22.5f);                   // Store compensation, (humidityRh, temperatureC) → void
    // Used by later read / read_raw / read_voc_index calls.
    sensor.clear_compensation();                             // Default compensation, () → void
    sensor.reset_algorithm();                                // Reset the algorithm, () → void
    // Drops the learned baseline; the 45 s blackout restarts.
    sensor.heater_off();                                     // Heater off, () → bool
    // Command 0x3615; the next measurement restarts the hotplate (allow warm-up).
    printk("serial word 0 via read_word: 0x%04lx\n", (long)sensor.read_word(0x3682));   // Raw read, (command) → int32_t
    // Writes the command, waits 30 ms, reads one CRC-checked word.
    const uint8_t compensation[4] = {0x80, 0x00, 0x66, 0x66};
    sensor.write_command(0x260F, compensation, 4);           // Raw write, (command, data, len) → bool
    // The driver appends a CRC to every parameter word.
    // sensor.soft_reset(generalCall);                       // General-call soft reset, (generalCall) → bool
    // generalCall is a Connection bound to address 0x00; resets every general-call device on the bus.
    return 0;
}
