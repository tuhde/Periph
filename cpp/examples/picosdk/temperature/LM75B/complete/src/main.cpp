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

    LM75BFull sensor(connection);                            // Create LM75B Full driver, (connection)
    sensor.init();                                           // Initialise, () → void
    // Reads Conf once into a shadow copy; later changes are read-modify-write on it.

    char a[32];
    float t = sensor.readTemperature();                      // Read temperature, () → °C
    // Temp register, 11 bits two's complement, 0.125 °C per LSB.
    P("temperature %s C\n", fmt3(a, sizeof(a), t));
    P("raw %d\n", (int)sensor.readRaw());                    // Read raw count, () → int16_t
    // Signed 11-bit count; temperature = count × 0.125 °C.

    P("config 0x%02X\n", sensor.readConfig());               // Read Conf, () → uint8_t
    // Reset value 0x00; also refreshes the shadow copy.
    sensor.writeConfig(0x00);                                // Write Conf, (value) → void
    // Bits 7:5 are reserved and forced to 0.

    sensor.setTos(30.0f);                                    // Set Tos, (celsius) → void
    // Rounded to 0.5 °C, clamped to -55..+125 °C.
    sensor.setThyst(28.0f);                                  // Set Thyst, (celsius) → void
    // Same 9-bit coding as Tos.
    P("Tos %s C\n", fmt3(a, sizeof(a), sensor.getTos()));    // Read Tos, () → °C
    // 9 bits in bits 15:7, 0.5 °C per LSB.
    P("Thyst %s C\n", fmt3(a, sizeof(a), sensor.getThyst())); // Read Thyst, () → °C
    // 9 bits in bits 15:7, 0.5 °C per LSB.

    sensor.setFaultQueue(2);                                 // Set fault queue, (count) → bool
    // 1, 2, 4 or 6 consecutive conversions; false for other counts.
    sensor.setOsPolarity(false);                             // Set OS polarity, (activeHigh) → void
    // OS_POL bit; false = active low (default).
    sensor.setOsMode(true);                                  // Set OS mode, (interrupt) → void
    // OS_COMP_INT bit; true = interrupt mode, cleared by any register read.

    sensor.shutdown();                                       // Shut down, () → void
    // SHUTDOWN bit; Temp keeps its last value, I2C stays active.
    P("shutdown %d\n", sensor.isShutdown() ? 1 : 0);         // Read shutdown state, () → bool
    // Conf bit 0.
    sensor.wake();                                           // Wake, () → void
    // The next conversion result is ready after <= 100 ms.
    DELAY(100);

    auto onOs = [](float c) { char b[32]; P("OS at %s C\n", fmt3(b, sizeof(b), c)); };
    sensor.onInterrupt(onOs);                                // Subscribe to OS edges, (callback, intPin=nullptr) → void
    // Needs an InputPin on the OS output (connection.intPin() or the intPin argument).
    P("OS active %d\n", sensor.pollInterrupt() ? 1 : 0);     // Poll the OS model, () → bool
    // Reads Temp (resets an interrupt-mode OS), then Tos and Thyst.
    sensor.offInterrupt();                                   // Unsubscribe, () → void

    sensor.writeConfig(0x00);                                // Write Conf, (value) → void
    // Back to the power-on default.
    sensor.setTos(80.0f);                                    // Set Tos, (celsius) → void
    sensor.setThyst(75.0f);                                  // Set Thyst, (celsius) → void
    return 0;
}
