#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif

#include <Arduino.h>
#include <Wire.h>
#include <Periph.h>

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { Serial.print("PASS "); Serial.println(label); passed++; }
    else       { Serial.print("FAIL "); Serial.println(label); failed++; }
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    Wire.begin(TEST_SDA, TEST_SCL, 100000);
    I2CConnection connection(Wire, BU9796Minimal::I2C_ADDRESS);

    BU9796Minimal lcd(connection);                           // Create BU9796 driver, (connection)
    check_true(lcd.init(), "init");                          // Run start sequence, () → bool

    bool ok = lcd.setSegment(0, 0) && lcd.setSegment(14, 7); // Set one segment, (seg, com, on) → bool
    const uint8_t raw[2] = {0xFF, 0x81};
    ok = ok && lcd.writeRaw(5, raw, 2) && lcd.update() && lcd.clear();
    check_true(ok, "write_segments");

    BU9796Full full(connection);                             // Create BU9796 Full driver, (connection)
    full.init();
    check_true((full.readRegister(2) & 0x04) != 0, "reg2_display_on");  // Read register, (which 1–2) → int
    check_true((full.readRegister(2) & 0x30) == 0x20, "reg2_fixed_bits");

    full.setContrast(17);                                    // Set EVR, (evr 0–31) → bool
    check_true((full.readRegister(1) & 0x1F) == 17, "reg1_evr");
    full.setContrast(0);
    check_true((full.readRegister(1) & 0x1F) == 0, "reg1_evr_zero");

    full.setDuty(false);                                     // Set duty, (duty8) → bool
    bool dutyQuarter = (full.readRegister(1) & 0x40) != 0;
    full.setDuty(true);
    check_true(dutyQuarter && (full.readRegister(1) & 0x40) == 0, "reg1_duty");

    full.setFrameRate(233);                                  // Set frame frequency, (hz) → bool
    check_true((full.readRegister(1) & 0x80) != 0, "reg1_frsel");
    full.setFrameRate(50);
    check_true((full.readRegister(2) >> 6) == 3 && (full.readRegister(1) & 0x80) == 0, "reg2_frame_frequency");
    full.setFrameRate(80);

    full.allPixels(BU9796Full::PIXELS_ON);                   // All-pixel mode, (mode) → bool
    check_true((full.readRegister(2) & 0x03) == 0x02, "reg2_apon");
    full.allPixels(BU9796Full::PIXELS_OFF);
    check_true((full.readRegister(2) & 0x03) == 0x01, "reg2_apoff");
    full.allPixels(BU9796Full::PIXELS_NORMAL);
    check_true((full.readRegister(2) & 0x03) == 0, "reg2_normal");

    full.setInversion(true);                                 // Set drive waveform, (line) → bool
    int line = full.readRegister(2) & 0x08;
    full.setInversion(false);
    check_true(line != (full.readRegister(2) & 0x08), "reg2_waveform_toggles");

    full.displayOff();                                       // Display off, () → bool
    check_true((full.readRegister(2) & 0x04) == 0, "reg2_display_off");
    full.displayOn();                                        // Display on, () → bool

    full.setSegment(4, 3);
    check_true(full.getPixel(4, 3) && !full.getPixel(4, 2), "get_pixel");  // Read shadow pixel, (seg, com) → bool

    full.softwareReset();                                    // Software reset, () → bool
    check_true((full.readRegister(2) & 0x04) == 0, "software_reset_display_off");
    full.update();
    full.displayOn();
    check_true((full.readRegister(2) & 0x04) != 0, "display_on_after_reset");
    full.displayOff();

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
