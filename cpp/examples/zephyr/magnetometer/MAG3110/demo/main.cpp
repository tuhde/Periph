#include <math.h>
#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "MAG3110.h"

#define I2C_NODE DT_NODELABEL(i2c0)

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, MAG3110Minimal::ADDRESS);

    MAG3110Full sensor(connection);                          // Create MAG3110 driver, (connection)
    sensor.init();                                           // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → bool

    // --- Identity and die temperature ---
    uint8_t id = 0;
    float temp = 0;
    sensor.who_am_i(id);                                     // Device ID, (id&) → bool (0xC4)
    sensor.read_temperature(temp);                           // Die temperature, (celsius&) → bool
    printk("WHO_AM_I 0x%02x  die temperature %.0f C\n", id, temp);

    // --- Hard-iron calibration ---
    // Rotate the board slowly through all orientations: 800 samples at 80 Hz take 10 s.
    printk("rotate the board for 10 s ...\n");
    int16_t ox = 0, oy = 0, oz = 0;
    sensor.calibrate_offsets(800, ox, oy, oz);               // Hard-iron calibration, (samples, x&, y&, z&) → bool counts
    printk("stored offsets %d %d %d counts\n", ox, oy, oz);

    // --- Compass: every 200 ms for 20 s ---
    // The Earth's field is 25–65 µT depending on the location.
    for (int i = 0; i < 100; ++i) {
        float x, y, z, heading = 0;
        if (!sensor.read_field(x, y, z)) continue;           // Read magnetic field, (x&, y&, z&) → bool µT
        sensor.heading(heading);                             // Compass heading, (heading&) → bool degrees 0–360
        printk("%6.1f uT  heading %5.1f deg\n", sqrtf(x * x + y * y + z * z), heading);
        k_sleep(K_MSEC(200));
    }

    // --- Triggered measurement from STANDBY ---
    // The chip measures once and drops back to STANDBY (only the digital blocks stay powered).
    float tx = 0, ty = 0, tz = 0;
    sensor.standby();                                        // STANDBY, () → bool
    sensor.trigger(tx, ty, tz);                              // Triggered measurement, (x&, y&, z&) → bool µT
    printk("triggered %.1f %.1f %.1f uT\n", tx, ty, tz);
    sensor.active();                                         // ACTIVE, () → bool

    // --- Magnetic sensor reset ---
    // Restores operation after a field above ±1000 µT (e.g. a magnet held close).
    sensor.sensor_reset();                                   // Magnetic sensor reset, () → bool
    sensor.read_field(tx, ty, tz);
    printk("after reset %.1f %.1f %.1f uT\n", tx, ty, tz);
    return 0;
}
