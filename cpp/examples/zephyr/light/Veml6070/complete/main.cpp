#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Veml6070.h"

#define I2C_NODE DT_NODELABEL(i2c0)

static void onAck(uint8_t status) {
    printk("ACK callback %u\n", (unsigned)status);
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, 0x38);
    I2CConnectionZephyr connectionMsb(i2c_dev, 0x39);
    I2CConnectionZephyr ara(i2c_dev, 0x18);
    VEML6070Full sensor(connection, connectionMsb, &ara);           // Create VEML6070 driver, (connection, connectionMsb, araConnection=nullptr) → void
                                                                    // araConnection is only needed by pollInterrupt()
    sensor.init();                                                  // Clear ACK, start at 1T, () → bool
                                                                    // writes command 0x06

    printk("refresh time %.3f s\n", (double)sensor.refreshTime(300.0f));  // Refresh time, (rsetKohm=300) → float s
                                                                    // RSET / 2.4 ms x IT factor
    k_sleep(K_MSEC(200));
    uint16_t steps = 0;
    sensor.readUva(steps);                                          // Read UVA, (steps&) → bool
                                                                    // MSB from 0x39, then LSB from 0x38
    printk("UVA %u steps\n", (unsigned)steps);
    float irradiance = 0;
    sensor.readIrradiance(irradiance, 300.0f);                      // Read irradiance, (irradiance&, rsetKohm=300) → bool
                                                                    // W/m², 0.05 W/m² per step at 100 ms refresh
    printk("irradiance %.3f W/m2\n", (double)irradiance);

    sensor.setIntegrationTime(2.0f);                                // Set integration time, (factor 0.5|1|2|4) → bool
    printk("integration time %.1f T\n", (double)sensor.getIntegrationTime());  // Get integration time, () → float
                                                                    // from the shadow command (no read-back)
    printk("command 0x%02X\n", (unsigned)sensor.command());         // Last command byte, () → uint8_t
                                                                    // 0x0A at 2T

    sensor.shutdown();                                              // Enter shutdown, () → bool
                                                                    // 1 µA, SD = 1
    sensor.wake();                                                  // Leave shutdown, () → bool
                                                                    // wait one refresh time before reading

    sensor.setAck(true, 145);                                       // Configure ACK, (enabled, thresholdSteps=102) → bool
                                                                    // threshold 102 or 145 steps
    sensor.setAck(false);

    bool subscribed = sensor.onInterrupt(onAck);                    // Subscribe, (callback, intPin=nullptr) → bool
                                                                    // false without an INT pin wired to ACK
    printk("subscribed %d\n", (int)subscribed);
    sensor.enableInterrupt(102);                                    // Enable ACK, (thresholdSteps=102) → bool
    printk("ARA %d\n", sensor.pollInterrupt());                     // Read the ARA, () → int
                                                                    // 1 if the sensor was alerting (releases ACK), -1 without ARA connection
    sensor.disableInterrupt();                                      // Disable ACK, () → bool
    sensor.offInterrupt();                                          // Unsubscribe, () → void
    return 0;
}
