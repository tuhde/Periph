#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "LM75B.h"

#define P(...) printf(__VA_ARGS__)
#define DELAY(ms) sleep_ms(ms)

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
}

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, LM75BMinimal::I2C_ADDRESS);

    // Thermal watchdog: Tos 30 °C, Thyst 28 °C, fault queue 2, OS in interrupt mode.
    // Warm the sensor with a finger to trigger it; then shutdown/wake and the
    // defaults (Tos 80 °C, Thyst 75 °C) are restored.
    LM75BFull sensor(connection);                            // Create LM75B Full driver, (connection)
    sensor.init();                                           // Initialise, () → void

    char a[32], b[32];
    sensor.setTos(30.0f);                                    // Set Tos, (celsius) → void
    sensor.setThyst(28.0f);                                  // Set Thyst, (celsius) → void
    sensor.setFaultQueue(2);                                 // Set fault queue, (count) → bool
    sensor.setOsMode(true);                                  // Set OS mode, (interrupt) → void
    P("Tos %s C, Thyst %s C\n", fmt3(a, sizeof(a), sensor.getTos()), fmt3(b, sizeof(b), sensor.getThyst())); // Read Tos, () → °C; Read Thyst, () → °C
    P("warm the sensor with a finger ...\n");
    for (int i = 0; i < 30; ++i) {
        float t = sensor.readTemperature();                  // Read temperature, () → °C
        bool os = sensor.pollInterrupt();                    // Poll the OS model, () → bool
        P("%s C  OS %s\n", fmt3(a, sizeof(a), t), os ? "ACTIVE" : "inactive");
        DELAY(1000);
    }

    sensor.shutdown();                                       // Shut down, () → void
    P("shutdown %d\n", sensor.isShutdown() ? 1 : 0);         // Read shutdown state, () → bool
    DELAY(2000);
    P("frozen %s C\n", fmt3(a, sizeof(a), sensor.readTemperature())); // Read temperature, () → °C
    sensor.wake();                                           // Wake, () → void
    DELAY(100);
    P("awake %s C\n", fmt3(a, sizeof(a), sensor.readTemperature())); // Read temperature, () → °C

    sensor.writeConfig(0x00);                                // Write Conf, (value) → void
    sensor.setTos(80.0f);                                    // Set Tos, (celsius) → void
    sensor.setThyst(75.0f);                                  // Set Thyst, (celsius) → void
    return 0;
}
