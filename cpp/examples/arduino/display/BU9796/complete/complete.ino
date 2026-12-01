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
    I2CConnection connection(Wire, BU9796Minimal::I2C_ADDRESS);

    BU9796Full lcd(connection);                              // Create BU9796 Full driver, (connection)
    lcd.init();                                              // Run start sequence, () → bool
                                                             // reset, 80 Hz, EVR 0, 1/8 duty, RAM cleared, display on

    lcd.setSegment(3, 5);                                    // Set one segment, (seg 0–14, com 0–7, on) → bool
                                                             // updates the shadow RAM and writes that column
    logPrintf("pixel 3/5: %d\n", lcd.getPixel(3, 5));           // Read shadow pixel, (seg 0–14, com 0–7) → bool
                                                             // no bus access
    const uint8_t raw[3] = {0xFF, 0x81, 0x42};
    lcd.writeRaw(0, raw, sizeof(raw));                       // Write display data, (address 0–14, data, len) → bool
                                                             // bit n = COMn; also copied into the shadow RAM
    lcd.update();                                            // Write whole shadow RAM, () → bool
                                                             // one transaction of 15 bytes
    lcd.clear();                                             // Clear all segments, () → bool
    lcd.setContrast(10);                                     // Set EVR, (evr 0–31) → bool
                                                             // V0 = 0.75 × VLCD at EVR 10
    lcd.setDuty(true);                                       // Set duty, (duty8) → bool
                                                             // true = 1/8 duty + 1/4 bias, false = 1/4 duty + 1/3 bias
    lcd.setFrameRate(71);                                    // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → bool
                                                             // DISCTL plus the MODESET 200 Hz-mode bit
    lcd.setInversion(true);                                  // Set drive waveform, (line) → bool
                                                             // true = line inversion, false = frame inversion
    lcd.allPixels(BU9796Full::PIXELS_ON);                    // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    lcd.allPixels(BU9796Full::PIXELS_NORMAL);                // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
                                                             // back to showing the RAM
    logPrintf("REG1: 0x%02X\n", lcd.readRegister(1));           // Read register, (which 1–2) → int, -1 on error
    logPrintf("REG2: 0x%02X\n", lcd.readRegister(2));           // Read register, (which 1–2) → int, -1 on error
                                                             // REG2 bit 2 = display on
    lcd.softwareReset();                                     // Software reset, () → bool
                                                             // display off, defaults restored, RAM kept
    lcd.update();                                            // Write whole shadow RAM, () → bool
    lcd.displayOn();                                         // Display on, () → bool
                                                             // waits two frames before returning
    lcd.displayOff();                                        // Display off, () → bool
    logPrintf("done\n");
}

void loop() {}
