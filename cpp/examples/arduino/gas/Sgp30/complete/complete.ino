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
    I2CConnection connection(Wire, SGP30Minimal::ADDRESS);

    SGP30Full sensor(connection);                            // Create SGP30 driver, (connection)
    // The sensor has the fixed address 0x58 and is a 1.8 V device (level-shift on 3.3 V hosts).
    sensor.init();                                           // Read serial ID, Init_air_quality, () → bool
    // The serial ID read is the presence check; Init_air_quality starts the 15 s initialisation phase.

    uint64_t serial = 0;
    sensor.serial_id(serial);                                // Serial ID, (serial&) → bool
    // Command 0x3682, three CRC-checked words.
    logPrintf("serial %04x%08lx\n", (unsigned)(serial >> 32), (unsigned long)(serial & 0xFFFFFFFFUL));
    logPrintf("feature set 0x%04lx\n", (long)sensor.feature_set());   // Feature set, () → int32_t
    // Command 0x202F, e.g. 0x0020.
    bool passed = false;
    sensor.self_test(passed);                                // Self-test, (passed&) → bool
    // Command 0x2032, 220 ms; a production test that disturbs the algorithm, so re-init afterwards.
    logPrintf("self-test %s\n", passed ? "passed" : "failed");
    sensor.init_air_quality();                               // Init_air_quality, () → bool
    // Command 0x2003; the next 15 s return 400 ppm / 0 ppb.

    SGP30Measurement m;
    sensor.read(m);                                          // Measure air quality, (measurement&) → bool
    // Command 0x2008, waits 12 ms; call once per second.
    logPrintf("CO2eq %u ppm  TVOC %u ppb\n", (unsigned)m.co2eq_ppm, (unsigned)m.tvoc_ppb);
    logPrintf("CO2eq %ld ppm\n", (long)sensor.read_co2eq());   // CO₂eq, () → int32_t ppm
    // One air-quality measurement, CO₂eq word only.
    logPrintf("TVOC %ld ppb\n", (long)sensor.read_tvoc());     // TVOC, () → int32_t ppb
    // One air-quality measurement, TVOC word only.
    uint16_t h2 = 0, ethanol = 0;
    sensor.read_raw(h2, ethanol);                            // Raw signals, (h2&, ethanol&) → bool
    // Command 0x2050, 25 ms; ln(c/c_ref) = (s_ref - s_out) / 512.
    logPrintf("raw H2 %u, ethanol %u\n", (unsigned)h2, (unsigned)ethanol);
    uint16_t co2eqBase = 0, tvocBase = 0;
    sensor.get_baseline(co2eqBase, tvocBase);                // Baseline, (co2eq&, tvoc&) → bool
    // Command 0x2015; store it in non-volatile memory.
    sensor.set_baseline(co2eqBase, tvocBase);                // Restore baseline, (co2eq, tvoc) → bool
    // Command 0x201E; the driver sends TVOC first, only valid after Init_air_quality.
    sensor.set_humidity(11.57f);                             // Absolute humidity, (absoluteHumidityGM3) → bool
    // Command 0x2061, 8.8 fixed point; 0 turns the compensation off.
    float ah = sensor.set_humidity_from_rh(50.0f, 25.0f);    // Humidity from RH and T, (humidityRh, temperatureC) → float g/m³
    // About 11.5 g/m³ at 50 %RH and 25 °C.
    logPrintf("absolute humidity %ld.%02ld g/m3\n", (long)ah, (long)(ah * 100) % 100);
    logPrintf("raw read 0x%04lx\n", (long)sensor.read_word(0x202F));   // Raw read, (command) → int32_t
    // Writes the command, waits 10 ms, reads one CRC-checked word.
    const uint8_t humidityDefault[2] = {0x0B, 0x92};
    sensor.write_command(0x2061, humidityDefault, 2);        // Raw write, (command, data, len) → bool
    // The driver appends a CRC to every parameter word.
    // sensor.soft_reset(generalCall);                       // General-call soft reset, (generalCall) → bool
    // generalCall is a Connection bound to address 0x00; resets every general-call device on the bus.
}

void loop() {}
