#include <math.h>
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

static void onField(float x, float y, float z) {
    logPrintf("DRDY  %.1f %.1f %.1f uT\n", x, y, z);
}

void setup() {
    Serial.begin(115200);
    Wire.begin();
    I2CConnection connection(Wire, AK8975Minimal::ADDRESS);

    AK8975Full sensor(connection);                           // Create AK8975 driver, (connection)
    sensor.init();                                           // Check WIA, read the fuse-ROM sensitivity, () → bool

    // --- Identity ---
    uint8_t id = 0, info = 0;
    sensor.who_am_i(id);                                     // Device ID, (id&) → bool
    sensor.info(info);                                       // AKM device information, (info&) → bool
    uint8_t asax, asay, asaz;
    sensor.read_sensitivity(asax, asay, asaz);               // Fuse-ROM sensitivity values, (asax&, asay&, asaz&) → void
    logPrintf("WIA 0x%02x  INFO 0x%02x  ASA %u %u %u\n", id, info, asax, asay, asaz);

    // --- Self-test ---
    // The internal magnetic source must give |X|, |Y| <= 100 and -1000 <= Z <= -300 counts.
    bool passed = false;
    float x, y, z;
    sensor.self_test(passed, x, y, z);                       // Self-test, (passed&, x&, y&, z&) → bool
    logPrintf("self-test %s (%.0f %.0f %.0f)\n", passed ? "PASSED" : "FAILED", x, y, z);

    // --- Hard-iron calibration ---
    // Rotate the board slowly in all directions for 10 s.
    logPrintf("rotate the board for 10 s ...\n");
    sensor.calibrate(10.0f, x, y, z);                        // Min/max calibration, (seconds, x&, y&, z&) → bool
    logPrintf("offset %.1f %.1f %.1f uT\n", x, y, z);

    // --- Digital compass: 5 Hz for 20 s ---
    for (int i = 0; i < 100; ++i) {
        float heading = 0;
        if (sensor.read_field(x, y, z) &&                    // Measure magnetic field, (x&, y&, z&) → bool µT
            sensor.heading(heading, 0.0f) && i % 5 == 0) {   // Compass heading, (heading&, declinationDeg = 0) → bool
            logPrintf("%6.1f uT  heading %5.1f deg\n", sqrtf(x * x + y * y + z * z), heading);
        }
        delay(200);
    }

    // --- Status flags: DRDY clears when ST2 is read ---
    bool drdy, hofl, derr;
    sensor.read_field(x, y, z);
    sensor.read_status(drdy, hofl, derr);                    // Status flags, (drdy&, hofl&, derr&) → bool
    logPrintf("flags: DRDY %d HOFL %d DERR %d\n", drdy, hofl, derr);
    sensor.read_status(drdy, hofl, derr);
    logPrintf("after reading ST2: DRDY %d\n", drdy);

    // --- DRDY interrupt (needs a DRDY pin on the connection, else poll) ---
    logPrintf("poll_interrupt %d\n", sensor.poll_interrupt());   // DRDY flag, () → bool
    sensor.on_interrupt(onField);                            // Subscribe to DRDY, (callback(x, y, z), intPin = nullptr) → void
    delay(1000);
    sensor.off_interrupt();                                  // Unsubscribe, () → void
    sensor.set_offset(0.0f, 0.0f, 0.0f);                     // Hard-iron offset, (x, y, z µT) → void
    sensor.get_offset(x, y, z);                              // Hard-iron offset, (x&, y&, z&) → void
    sensor.power_down();                                     // Power-down mode, () → bool
}

void loop() {}
