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
    const float RSET_KOHM = 300.0f;                                 // resistor on the RSET pin of the board
    VEML6070Full sensor(connection, connectionMsb, &ara);           // Create VEML6070 driver, (connection, connectionMsb, araConnection) → void
    sensor.init();                                                  // Clear ACK, start at 1T, () → bool

    // --- UVA monitor -----------------------------------------------------
    // Refresh time for the configured RSET
    float period = sensor.refreshTime(RSET_KOHM);                   // Refresh time, (rsetKohm) → float s
    unsigned periodMs = (unsigned)(period * 1000.0f + 0.5f);
    printk("refresh time %u ms at RSET %.0f kOhm\n", periodMs, (double)RSET_KOHM);

    // UVA steps and irradiance every refresh period for 20 s
    uint16_t steps = 0;
    for (unsigned t = 0; t < 20000; t += periodMs) {
        k_sleep(K_MSEC(periodMs));
        sensor.readUva(steps);                                      // Read UVA, (steps&) → bool
        printk("%5u steps  %.3f W/m2\n", (unsigned)steps, (double)(steps * 0.05f * 100.0f / (period * 1000.0f)));
    }
    float irradiance = 0;
    k_sleep(K_MSEC(periodMs));
    sensor.readIrradiance(irradiance, RSET_KOHM);                   // Read irradiance, (irradiance&, rsetKohm) → bool
    printk("irradiance %.3f W/m2\n", (double)irradiance);

    // Step through the integration times: the count scales with the time
    const float factors[4] = {0.5f, 1.0f, 2.0f, 4.0f};
    for (float factor : factors) {
        sensor.setIntegrationTime(factor);                          // Set integration time, (factor) → bool
        k_sleep(K_MSEC((unsigned)(2000.0f * sensor.refreshTime(RSET_KOHM))));  // discard the sample in progress
        sensor.readUva(steps);
        printk("IT %.1fT (cmd 0x%02X): %u steps\n", (double)sensor.getIntegrationTime(), (unsigned)sensor.command(), (unsigned)steps);
    }
    sensor.setIntegrationTime(1.0f);

    // Shutdown and wake
    sensor.shutdown();                                              // Enter shutdown, () → bool
    printk("shut down, cmd 0x%02X\n", (unsigned)sensor.command());  // Last command byte, () → uint8_t
    k_sleep(K_MSEC(1000));
    sensor.wake();                                                  // Leave shutdown, () → bool
    k_sleep(K_MSEC(periodMs));
    sensor.readUva(steps);
    printk("awake: %u steps\n", (unsigned)steps);

    // ACK output at 102 steps: hold a UV source near the sensor
    sensor.setAck(true, 145);                                       // Configure ACK, (enabled, thresholdSteps) → bool
    sensor.enableInterrupt(102);                                    // Enable ACK, (thresholdSteps=102) → bool
    for (int i = 0; i < 20; i++) {                                  // 10 s of explicit ARA reads
        k_sleep(K_MSEC(500));
        sensor.readUva(steps);
        printk("%5u steps  ARA %d\n", (unsigned)steps, sensor.pollInterrupt());  // Read the ARA, () → int
    }
    if (sensor.onInterrupt(onAck)) {                                // Subscribe, (callback, intPin=nullptr) → bool
        k_sleep(K_MSEC(10000));                                     // 10 s of callbacks from the ACK pin
    }
    sensor.offInterrupt();                                          // Unsubscribe, () → void
    sensor.disableInterrupt();                                      // Disable ACK, () → bool
    printk("done\n");
    return 0;
}
