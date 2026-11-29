#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "TEA5767.h"

#define I2C_NODE DT_NODELABEL(i2c0)
#define TEA5767_ADDR 0x60

#define OUT printk
#define DELAY_MS(ms) k_msleep(ms)

// Prints a frequency in MHz as "ddd.dd" with integer formatting only
// (printk and some embedded printf builds have no float support).
static void print_mhz(const char* label, float mhz) {
    int centi = (int)(mhz * 100.0f + 0.5f);
    OUT("%s%d.%02d MHz\n", label, centi / 100, centi % 100);
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, TEA5767_ADDR);
    TEA5767Minimal fm(connection, 100.0f);                     // Create TEA5767 driver, (connection, frequency_mhz=100.0 MHz)

    while (true) {
        float freq;
        if (fm.seek(true, freq)) {                             // Seek next station, (up=true, &frequency_mhz) → bool
            print_mhz("Station: ", freq);
        } else {
            fm.set_frequency(87.5f);                           // Tune to frequency, (frequency_mhz MHz) → bool
        }
        DELAY_MS(3000);
    }
    return 0;
}
