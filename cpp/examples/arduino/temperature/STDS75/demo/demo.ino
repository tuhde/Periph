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
    I2CConnection connection(Wire, STDS75Minimal::I2C_ADDRESS);

    // Resolution sweep (9-12 bit, one reading per conversion time), then thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2, OS in interrupt mode.
    // Warm the sensor with a finger to trigger it; then shutdown/wake and the
    // defaults (TOS 80 °C, THYS 75 °C) are restored.
    STDS75Full sensor(connection);                            // Create STDS75 Full driver, (connection)
    sensor.init();                                           // Initialise, () → void

    char a[32], b[32];
    // --- Power-on configuration ---
    P("config 0x%02X\n", sensor.readConfig());               // Read CONF, () → uint8_t
    P("TOS %s C, THYS %s C\n", fmt3(a, sizeof(a), sensor.getTos()), fmt3(b, sizeof(b), sensor.getThys())); // Read TOS, () → °C; Read THYS, () → °C

    // --- One reading per conversion time at 9, 10, 11 and 12 bit ---
    for (uint8_t bits = 9; bits <= 12; ++bits) {
        sensor.setResolution(bits);                          // Set resolution, (bits) → bool
        float wait = sensor.conversionTime();                // Read conversion time, () → s
        DELAY((unsigned)(wait * 1000));
        float t = sensor.readTemperature();                  // Read temperature, () → °C
        P("%d bit  %s C  after %s s\n", (int)sensor.getResolution(), fmt3(a, sizeof(a), t), fmt3(b, sizeof(b), wait)); // Read resolution, () → uint8_t
    }
    P("raw %d\n", (int)sensor.readRaw());                    // Read raw value, () → int16_t
    sensor.setResolution(9);                                 // Set resolution, (bits) → bool
    sensor.setTos(30.0f);                                    // Set TOS, (celsius) → void
    sensor.setThys(28.0f);                                  // Set THYS, (celsius) → void
    sensor.setFaultTolerance(2);                                 // Set fault tolerance, (count) → bool
    sensor.setThermostatMode(true);                                  // Set thermostat mode, (interrupt) → void
    P("TOS %s C, THYS %s C\n", fmt3(a, sizeof(a), sensor.getTos()), fmt3(b, sizeof(b), sensor.getThys())); // Read TOS, () → °C; Read THYS, () → °C
    P("warm the sensor with a finger ...\n");
    for (int i = 0; i < 30; ++i) {
        float t = sensor.readTemperature();                  // Read temperature, () → °C
        bool os = sensor.pollInterrupt();                    // Poll the alert model, () → bool
        P("%s C  OS %s\n", fmt3(a, sizeof(a), t), os ? "ACTIVE" : "inactive");
        DELAY(1000);
    }

    sensor.shutdown();                                       // Shut down, () → void
    P("shutdown %d\n", sensor.isShutdown() ? 1 : 0);         // Read shutdown state, () → bool
    DELAY(2000);
    P("frozen %s C\n", fmt3(a, sizeof(a), sensor.readTemperature())); // Read temperature, () → °C
    sensor.wake();                                           // Wake, () → void
    DELAY(200);
    P("awake %s C\n", fmt3(a, sizeof(a), sensor.readTemperature())); // Read temperature, () → °C

    sensor.writeConfig(0x00);                                // Write CONF, (value) → void
    sensor.setTos(80.0f);                                    // Set TOS, (celsius) → void
    sensor.setThys(75.0f);                                  // Set THYS, (celsius) → void
}

void loop() {}
