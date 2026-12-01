#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "BU9796.h"

#define I2C_NODE DT_NODELABEL(i2c0)

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, BU9796Minimal::I2C_ADDRESS);

    BU9796Minimal lcd(connection);                           // Create BU9796 driver, (connection)
    lcd.init();                                              // Run start sequence, () → bool

    for (uint8_t seg = 0; seg < BU9796Minimal::SEGMENTS; seg++) {
        lcd.setSegment(seg, 0, true);                        // Set one segment, (seg 0–14, com 0–7, on) → bool
        printk("segment %u on\n", seg);
        k_sleep(K_MSEC(200));
    }
    lcd.clear();                                             // Clear all segments, () → bool
    return 0;
}
