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
    I2CConnection connection(Wire, MAG3110Minimal::ADDRESS);

    MAG3110Full sensor(connection);                          // Create MAG3110 driver, (connection)
    sensor.init();                                           // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → bool

    // --- Identity and die temperature ---
    uint8_t id = 0;
    float temp = 0;
    sensor.who_am_i(id);                                     // Device ID, (id&) → bool (0xC4)
    sensor.read_temperature(temp);                           // Die temperature, (celsius&) → bool
    logPrintf("WHO_AM_I 0x%02x  die temperature %.0f C\n", id, temp);

    // --- Hard-iron calibration ---
    // Rotate the board slowly through all orientations: 800 samples at 80 Hz take 10 s.
    logPrintf("rotate the board for 10 s ...\n");
    int16_t ox = 0, oy = 0, oz = 0;
    sensor.calibrate_offsets(800, ox, oy, oz);               // Hard-iron calibration, (samples, x&, y&, z&) → bool counts
    logPrintf("stored offsets %d %d %d counts\n", ox, oy, oz);

    // --- Compass: every 200 ms for 20 s ---
    // The Earth's field is 25–65 µT depending on the location.
    for (int i = 0; i < 100; ++i) {
        float x, y, z, heading = 0;
        if (!sensor.read_field(x, y, z)) continue;           // Read magnetic field, (x&, y&, z&) → bool µT
        sensor.heading(heading);                             // Compass heading, (heading&) → bool degrees 0–360
        logPrintf("%6.1f uT  heading %5.1f deg\n", sqrtf(x * x + y * y + z * z), heading);
        delay(200);
    }

    // --- Triggered measurement from STANDBY ---
    // The chip measures once and drops back to STANDBY (only the digital blocks stay powered).
    float tx = 0, ty = 0, tz = 0;
    sensor.standby();                                        // STANDBY, () → bool
    sensor.trigger(tx, ty, tz);                              // Triggered measurement, (x&, y&, z&) → bool µT
    logPrintf("triggered %.1f %.1f %.1f uT\n", tx, ty, tz);
    sensor.active();                                         // ACTIVE, () → bool

    // --- Magnetic sensor reset ---
    // Restores operation after a field above ±1000 µT (e.g. a magnet held close).
    sensor.sensor_reset();                                   // Magnetic sensor reset, () → bool
    sensor.read_field(tx, ty, tz);
    logPrintf("after reset %.1f %.1f %.1f uT\n", tx, ty, tz);
}

void loop() {}
