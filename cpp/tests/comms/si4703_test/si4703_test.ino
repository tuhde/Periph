#include <Wire.h>
#include <Periph.h>

#ifndef TEST_ADDR
#define TEST_ADDR 0x10
#endif

I2CConnection connection(Wire, TEST_ADDR);

static int passed = 0;
static int failed = 0;

static void check_true(const char* label, bool condition) {
    if (condition) { Serial.print("PASS "); Serial.println(label); passed++; }
    else           { Serial.print("FAIL "); Serial.println(label); failed++; }
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    Wire.begin();
    char line[96];
    (void)line;

    Si4703Full fm(connection, 100.0f, 8);                                // Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=false) → Si4703Full
                                                                         // runs the initialization sequence (about 0.3 s) and tunes; check fm.found()

    check_true("found", fm.found());                                     // Initialization check, () → bool
    uint8_t part_dev, part_rev, part_fw;
    fm.part_info(part_dev, part_rev, part_fw);                           // Part identification, (device, revision, firmware) → void
    check_true("part_info device is Si4702 or Si4703", part_dev == 1 || part_dev == 9);
    float f = fm.frequency();                                            // Read tuned frequency, () → float MHz
    check_true("frequency near 100.0 MHz", f > 99.8f && f < 100.2f);
    fm.set_frequency(97.5f);                                             // Tune to frequency, (frequency_mhz) → bool
    f = fm.frequency();
    check_true("set_frequency: frequency near 97.5 MHz", f > 97.3f && f < 97.7f);
    fm.set_volume(10);                                                   // Set volume, (level) → void
    check_true("signal_strength in range", fm.signal_strength() <= 75);  // Read RSSI, () → uint8_t
    fm.mute(true);                                                       // Mute, (enable) → void
    fm.mute(false);
    float next;
    fm.seek(true, next);                                                 // Seek next station, (up, frequency_mhz) → bool
    check_true("seek: returns without hang", true);
    fm.set_mono(true);
    fm.set_mono(false);
    fm.configure_seek(25, 4, 8);
    check_true("poll_interrupt callable", fm.poll_interrupt() <= 3);
    fm.standby(true);                                                    // Power down, (enable) → void
    fm.standby(false);
    f = fm.frequency();
    check_true("standby/wake: frequency still valid", f > 87.4f && f < 108.1f);

    Serial.print("===DONE: "); Serial.print(passed);
    Serial.print(" passed, "); Serial.print(failed); Serial.println(" failed===");
}

void loop() {
}
