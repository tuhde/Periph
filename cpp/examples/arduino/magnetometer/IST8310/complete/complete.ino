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
    // Address 0x0C + CAD pins: 0x0C (both VSS) … 0x0F (both VDD); floating CAD pins give 0x0E.
    sensor.init();                                           // Check WAI, set 16× averaging and normal pulse duration, () → bool

    uint8_t id = 0;
    sensor.who_am_i(id);                                     // Device ID, (id&) → bool (0x10)
    logPrintf("WAI 0x%02x\n", id);

    float x, y, z;
    sensor.read_field(x, y, z);                              // Measure magnetic field, (x&, y&, z&) → bool µT
    // Single measurement (CNTL1 = 0x01), waits for DRDY (≤ 50 ms); false on a timeout.
    logPrintf("%.1f %.1f %.1f uT\n", x, y, z);
    int16_t rx, ry, rz;
    sensor.read_raw(rx, ry, rz);                             // Raw counts, (x&, y&, z&) → bool
    // Signed 16-bit counts, 3.3 LSB/µT.
    logPrintf("raw %d %d %d\n", rx, ry, rz);
    float heading = 0;
    sensor.heading(heading, 2.5f);                           // Compass heading, (heading&, declinationDeg = 0) → bool degrees 0–360
    // Sensor plane level: atan2(y, x) plus the declination.
    logPrintf("heading %.1f\n", heading);
    bool ready = false, overrun = false;
    sensor.data_ready(ready);                                // DRDY flag, (ready&) → bool
    sensor.data_overrun(overrun);                            // Data-overrun flag, (overrun&) → bool
    logPrintf("DRDY %d DOR %d\n", ready, overrun);
    sensor.set_averaging(4, 4);                              // Averaging, (xzSamples, ySamples: 1/2/4/8/16) → bool
    // More samples lower the noise at the cost of a longer measurement.
    sensor.set_offset(1.0f, -2.0f, 0.5f);                    // Hard-iron offset, (x, y, z µT) → void
    sensor.get_offset(x, y, z);                              // Hard-iron offset, (x&, y&, z&) → void
    sensor.set_offset(0.0f, 0.0f, 0.0f);
    sensor.calibrate(5.0f, x, y, z);                         // Min/max calibration, (seconds, x&, y&, z&) → bool
    // Rotate the board while it runs; the offset is stored and subtracted by read_field.
    logPrintf("offset %.1f %.1f %.1f uT\n", x, y, z);
    sensor.soft_reset();                                     // Software reset, () → bool
    // CNTL2 SRST, waits 50 ms and re-applies the defaults (16× averaging).
    // sensor.reset_pin();                                   // Pulse RSTN, () → bool
    // Needs an OutputPin on RSTN passed as rstPin to the constructor.
}

void loop() {}
