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
    // The FXMS3110CD variant answers at 0x0F; the same driver works there.
    sensor.init();                                           // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → bool
    // Defaults: CTRL_REG1 = 0x01 (ACTIVE, 80 Hz, OSR 16), CTRL_REG2 = 0x80 (AUTO_MRST_EN).

    uint8_t id = 0;
    sensor.who_am_i(id);                                     // Device ID, (id&) → bool (0xC4)
    logPrintf("WHO_AM_I 0x%02x\n", id);

    float x, y, z;
    sensor.read_field(x, y, z);                              // Read magnetic field, (x&, y&, z&) → bool µT
    // Waits for ZYXDR, then burst-reads OUT_X_MSB … OUT_Z_LSB; 0.10 µT/LSB.
    logPrintf("%.1f %.1f %.1f uT\n", x, y, z);
    int16_t rx, ry, rz;
    sensor.read_raw(rx, ry, rz);                             // Raw counts, (x&, y&, z&) → bool
    // Signed 16-bit counts; ±10000 counts = ±1000 µT.
    logPrintf("raw %d %d %d\n", rx, ry, rz);
    float heading = 0;
    sensor.heading(heading);                                 // Compass heading, (heading&) → bool degrees 0–360
    // atan2(y, x); the board must be level (no tilt compensation).
    logPrintf("heading %.1f\n", heading);
    float temp = 0;
    sensor.read_temperature(temp);                           // Die temperature, (celsius&) → bool
    // 1 °C/LSB with an untrimmed offset.
    logPrintf("die %.0f C\n", temp);
    uint8_t status = 0;
    sensor.read_status(status);                              // DR_STATUS, (status&) → bool
    logPrintf("DR_STATUS 0x%02x ZYXDR %d\n", status, sensor.poll_interrupt());   // ZYXDR flag, () → bool
    sensor.set_rate(10.0f, 32);                              // Data rate, (odrHz, oversampling = 16: 16/32/64/128) → bool
    // Nearest ODR = 80 / 2^(DR + OS) Hz; the chip passes through STANDBY.
    float odr = 0;
    uint8_t osr = 0;
    sensor.get_rate(odr, osr);                               // Data rate, (odrHz&, oversampling&) → bool
    logPrintf("%.2f Hz OSR %d\n", odr, osr);
    sensor.set_rate(80.0f, 16);
    sensor.set_fast_read(true);                              // Fast read, (on) → bool
    // Only the MSB registers are read: 256 counts (25.6 µT) resolution.
    sensor.read_raw(rx, ry, rz);
    sensor.set_fast_read(false);
    sensor.set_offsets(100, -200, 50);                       // User offsets, (x, y, z counts ±10000) → bool
    int16_t ox, oy, oz;
    sensor.get_offsets(ox, oy, oz);                          // User offsets, (x&, y&, z&) → bool counts
    logPrintf("offsets %d %d %d\n", ox, oy, oz);
    sensor.set_offsets(0, 0, 0);
    sensor.set_raw_mode(true);                               // Raw mode, (raw) → bool
    // RAW = 1 ignores the user offsets (the factory calibration stays applied).
    sensor.set_raw_mode(false);
    sensor.calibrate_offsets(200, ox, oy, oz);               // Hard-iron calibration, (samples, x&, y&, z&) → bool counts
    // Rotate the board while it samples; (max + min) / 2 is stored in the offset registers.
    logPrintf("calibrated %d %d %d\n", ox, oy, oz);
    sensor.standby();                                        // STANDBY, () → bool
    sensor.trigger(x, y, z);                                 // Triggered measurement, (x&, y&, z&) → bool µT
    // One measurement from STANDBY (TM = 1); the chip returns to STANDBY.
    sensor.active();                                         // ACTIVE, () → bool
    sensor.sensor_reset();                                   // Magnetic sensor reset, () → bool
    // Mag_RST: restores the sensor after a field above full scale; waits until it self-clears.
    sensor.on_interrupt([](float ix, float iy, float iz) {   // Data-ready callback, (callback, intPin = nullptr) → void
        logPrintf("INT1 %.1f %.1f %.1f\n", ix, iy, iz);
    });
    // Needs an InputPin on INT1 (argument or connection.intPin()); otherwise poll poll_interrupt().
    sensor.off_interrupt();                                  // Stop callbacks, () → void
}

void loop() {}
