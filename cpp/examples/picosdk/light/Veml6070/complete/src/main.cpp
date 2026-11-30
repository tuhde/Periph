#include <stdio.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Veml6070.h"

static void onAck(uint8_t status) {
    printf("ACK callback %u\n", (unsigned)status);
}

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x38);
    I2CConnectionPicoSDK connectionMsb(i2c0, 0x39);
    I2CConnectionPicoSDK ara(i2c0, 0x18);
    VEML6070Full sensor(connection, connectionMsb, &ara);           // Create VEML6070 driver, (connection, connectionMsb, araConnection=nullptr) → void
                                                                    // araConnection is only needed by pollInterrupt()
    sensor.init();                                                  // Clear ACK, start at 1T, () → bool
                                                                    // writes command 0x06

    printf("refresh time %.3f s\n", (double)sensor.refreshTime(300.0f));  // Refresh time, (rsetKohm=300) → float s
                                                                    // RSET / 2.4 ms x IT factor
    sleep_ms(200);
    uint16_t steps = 0;
    sensor.readUva(steps);                                          // Read UVA, (steps&) → bool
                                                                    // MSB from 0x39, then LSB from 0x38
    printf("UVA %u steps\n", (unsigned)steps);
    float irradiance = 0;
    sensor.readIrradiance(irradiance, 300.0f);                      // Read irradiance, (irradiance&, rsetKohm=300) → bool
                                                                    // W/m², 0.05 W/m² per step at 100 ms refresh
    printf("irradiance %.3f W/m2\n", (double)irradiance);

    sensor.setIntegrationTime(2.0f);                                // Set integration time, (factor 0.5|1|2|4) → bool
    printf("integration time %.1f T\n", (double)sensor.getIntegrationTime());  // Get integration time, () → float
                                                                    // from the shadow command (no read-back)
    printf("command 0x%02X\n", (unsigned)sensor.command());         // Last command byte, () → uint8_t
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
    printf("subscribed %d\n", (int)subscribed);
    sensor.enableInterrupt(102);                                    // Enable ACK, (thresholdSteps=102) → bool
    printf("ARA %d\n", sensor.pollInterrupt());                     // Read the ARA, () → int
                                                                    // 1 if the sensor was alerting (releases ACK), -1 without ARA connection
    sensor.disableInterrupt();                                      // Disable ACK, () → bool
    sensor.offInterrupt();                                          // Unsubscribe, () → void
    while (true) { sleep_ms(1000); }
    return 0;
}
