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
    I2CConnection connection(Wire, SGP40Minimal::ADDRESS);

    SGP40Full sensor(connection);                            // Create SGP40 driver, (connection)
    sensor.init();                                           // Read serial number, () → bool

    // --- Identity and self-test ---
    uint64_t serial = 0;
    sensor.serial_number(serial);                            // Serial number, (serial&) → bool
    logPrintf("serial %04x%08lx\n", (unsigned)(serial >> 32), (unsigned long)(serial & 0xFFFFFFFFUL));
    bool passed = false;
    sensor.self_test(passed);                                // Self-test (320 ms), (passed&) → bool
    logPrintf("self-test %s\n", passed ? "passed" : "failed");

    // --- VOC index monitor ---
    // The Gas Index Algorithm needs one sample per second. The VOC Index stays 0
    // during the 45 s blackout, then settles around 100 in clean indoor air.
    logPrintf("--- default compensation (50 %%RH, 25 C) ---\n");
    for (int second = 0; second < 90; ++second) {
        SGP40Measurement m;
        if (sensor.read(m) && second % 5 == 0) {             // Measure VOC signal, (measurement&) → bool
            logPrintf("%3d s  raw %5u  VOC index %3ld\n", second, (unsigned)m.voc_raw, (long)m.voc_index);
        }
        delay(1000);
    }

    // --- Live compensation ---
    // Feed the values of a humidity sensor (fixed numbers here) for accurate results.
    sensor.set_compensation(40.0f, 22.0f);                   // Store compensation, (humidityRh, temperatureC) → void
    uint16_t raw = 0;
    sensor.read_raw(raw);                                    // Raw signal, (raw&) → bool
    logPrintf("raw with live compensation: %u\n", (unsigned)raw);
    sensor.read_raw(raw, 60.0f, 24.0f);                      // Raw signal with explicit values, (raw&, humidityRh, temperatureC) → bool
    logPrintf("raw with explicit values: %u\n", (unsigned)raw);
    int32_t index = 0;
    sensor.read_voc_index(index);                            // VOC Index, (index&) → bool
    logPrintf("index: %ld\n", (long)index);

    // --- VOC event ---
    // Hold a marker pen or an alcohol wipe near the sensor: the raw signal drops
    // and the VOC Index rises above 100.
    logPrintf("--- VOC event: bring a marker pen near the sensor ---\n");
    for (int second = 0; second < 30; ++second) {
        SGP40Measurement m;
        if (sensor.read(m) && second % 5 == 0) {             // Measure VOC signal, (measurement&) → bool
            logPrintf("%3d s  raw %5u  VOC index %3ld\n", second, (unsigned)m.voc_raw, (long)m.voc_index);
        }
        delay(1000);
    }

    // --- Back to defaults, heater off and on ---
    sensor.clear_compensation();                             // Default compensation, () → void
    sensor.heater_off();                                     // Heater off, () → bool
    delay(2000);
    SGP40Measurement m;
    sensor.read(m);                                          // Measure VOC signal (restarts the hotplate), (measurement&) → bool
    logPrintf("after heater off: raw %u\n", (unsigned)m.voc_raw);

    // --- Algorithm reset ---
    sensor.reset_algorithm();                                // Reset the algorithm, () → void
    logPrintf("--- after reset_algorithm: the blackout restarts (index 0 for 45 s) ---\n");
    for (int second = 0; second < 50; ++second) {
        SGP40Measurement m;
        if (sensor.read(m) && second % 5 == 0) {             // Measure VOC signal, (measurement&) → bool
            logPrintf("%3d s  raw %5u  VOC index %3ld\n", second, (unsigned)m.voc_raw, (long)m.voc_index);
        }
        delay(1000);
    }

    // --- Raw command access ---
    logPrintf("serial word 0 via read_word: 0x%04lx\n", (long)sensor.read_word(0x3682));   // Raw read, (command) → int32_t
    sensor.write_command(0x3615);                            // Raw write, (command, data, len) → bool
    logPrintf("heater switched off via write_command\n");

    // --- Soft reset ---
    // The general-call reset reaches every device on the bus that supports
    // the general call, so it is skipped unless the SGP40 has its own bus.
    const bool dedicatedBus = false;
    if (dedicatedBus) {
        I2CConnection generalCall(Wire, 0x00);
        sensor.soft_reset(generalCall);                      // General-call soft reset, (generalCall) → bool
        logPrintf("soft reset done, algorithm cleared\n");
    } else {
        logPrintf("soft reset skipped (shared bus)\n");
    }
}

void loop() {}
