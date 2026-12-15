#include <zephyr/kernel.h>
#include <string.h>
#include <math.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Si4703.h"

#define I2C_NODE DT_NODELABEL(i2c0)
#define Si4703_ADDR 0x10

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, Si4703_ADDR);
    Si4703Minimal fm(connection, 100.0f, 8);                             // Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=false) → Si4703Minimal
                                                                         // runs the initialization sequence (about 0.3 s) and tunes; check fm.found()

    while (true) {
        float freq;
        if (fm.seek(true, freq)) {                                       // Seek to next station, (up=true, frequency_mhz) → bool
                                                                         // false at the band limit (SF/BL); the chip stops there (SKMODE=1)
            printk("station %d kHz\n", (int)lroundf((freq) * 1000.0f));
        }
        k_msleep(3000);
    }
    return 0;
}
