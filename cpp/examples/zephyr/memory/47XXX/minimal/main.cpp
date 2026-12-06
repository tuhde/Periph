#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include <stdint.h>
#include <string.h>
#include "I2CConnectionZephyr.h"
#include "47XXX.h"

#define I2C_NODE   DT_NODELABEL(i2c0)
#define RAM_ADDR   0x50

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, RAM_ADDR, nullptr, nullptr, 2);  // Create SRAM connection, (dev, addr, int=null, en=null, reg_bytes=2)
    EERAM47XXXMinimal ram(connection);                                    // Create 47XXX driver, (connection, size=512) → void
    uint8_t counter = 0;
    while (1) {
        ram.write_byte(0x0000, counter);                                        // Write a single byte, (address 0–size-1, value 0–255) → bool
        uint8_t value = ram.read_byte(0x0000);                                  // Read a single byte, (address 0–size-1) → uint8_t
        printk("Stored: %u\n", (unsigned)value);
        counter++;
        k_msleep(1000);
    }
    return 0;
}
