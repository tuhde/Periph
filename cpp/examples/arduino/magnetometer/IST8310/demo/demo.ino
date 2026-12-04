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

void setup() {
    Serial.begin(115200);
    Wire.begin();
    I2CConnection connection(Wire, IST8310Minimal::ADDRESS);

    IST8310Full sensor(connection);                          // Create IST8310 driver, (connection, rstPin = nullptr)
    sensor.init();                                           // Check WAI, set 16× averaging and normal pulse duration, () → bool

    // --- Identity ---
    uint8_t id = 0;
    sensor.who_am_i(id);                                     // Device ID, (id&) → bool (0x10)
    logPrintf("WAI 0x%02x\n", id);

    // --- Hard-iron calibration ---
    // Rotate the board slowly through all orientations for 10 s.
    logPrintf("rotate the board for 10 s ...\n");
    float x, y, z;
    sensor.calibrate(10.0f, x, y, z);                        // Min/max calibration, (seconds, x&, y&, z&) → bool
    sensor.get_offset(x, y, z);                              // Hard-iron offset, (x&, y&, z&) → void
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

    // --- Averaging and noise at rest ---
    // Keep the board still: the spread of 20 raw X readings shrinks with more averaging.
    const uint8_t counts[3] = {1, 4, 16};
    for (int n = 0; n < 3; ++n) {
        sensor.set_averaging(counts[n], counts[n]);          // Averaging, (xzSamples, ySamples: 1/2/4/8/16) → bool
        int16_t lo = 32767, hi = -32768;
        for (int i = 0; i < 20; ++i) {
            int16_t rx, ry, rz;
            if (sensor.read_raw(rx, ry, rz)) {               // Raw counts, (x&, y&, z&) → bool
                if (rx < lo) lo = rx;
                if (rx > hi) hi = rx;
            }
        }
        logPrintf("%2dx averaging: X spread %d counts\n", counts[n], hi - lo);
    }

    // --- Status flags ---
    bool ready = false, overrun = false;
    sensor.data_ready(ready);                                // DRDY flag, (ready&) → bool
    sensor.data_overrun(overrun);                            // Data-overrun flag, (overrun&) → bool
    logPrintf("data ready %d overrun %d\n", ready, overrun);

    // --- Soft reset restores the defaults (16x averaging) ---
    sensor.soft_reset();                                     // Software reset, () → bool
    sensor.set_offset(0.0f, 0.0f, 0.0f);                     // Hard-iron offset, (x, y, z µT) → void
    if (sensor.read_field(x, y, z)) logPrintf("after reset %.1f %.1f %.1f uT\n", x, y, z);
    // reset_pin() pulses RSTN instead; it needs an OutputPin passed as rstPin.
}

void loop() {}
