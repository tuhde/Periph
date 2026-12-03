#include <stdarg.h>
#include <Wire.h>
#include <Periph.h>

static void logPrintf(const char* fmt, ...) {
    char buf[128];
    va_list args;
    va_start(args, fmt);
    vsnprintf(buf, sizeof(buf), fmt, args);
    va_end(args);
    Serial.print(buf);
}

#define P(...) logPrintf(__VA_ARGS__)
#define DELAY(ms) delay(ms)

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
}

void setup() {
    Serial.begin(115200);
    Wire.begin();
    I2CConnection connection(Wire, LM75BMinimal::I2C_ADDRESS);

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
}

void loop() {}
