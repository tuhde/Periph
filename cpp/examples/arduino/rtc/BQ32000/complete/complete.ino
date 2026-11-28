#include <Wire.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <Periph.h>

I2CConnection connection(Wire, BQ32000Minimal::I2C_ADDRESS);            // Create I²C connection, (wire, addr=0x68)

static void out(const char* fmt, ...) {
    char text[128];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(text, sizeof(text), fmt, ap);
    va_end(ap);
    Serial.print(text);
}

static void print_dt(const BQ32000Minimal::DateTime& dt) {
    out("%04u-%02u-%02u %02u:%02u:%02u\n", (unsigned)dt.year, (unsigned)dt.month, (unsigned)dt.day,
        (unsigned)dt.hour, (unsigned)dt.minute, (unsigned)dt.second);
}

static void run(BQ32000Full& rtc) {
    BQ32000Minimal::DateTime set = {2026, 11, 28, 6, 14, 30, 0};
    rtc.setDatetime(set);                                               // Write calendar clock, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → bool
                                                                        // one 7-byte write; STOP = 0, OF = 0, century off
    BQ32000Minimal::DateTime dt;
    rtc.getDatetime(dt);                                                // Read calendar clock, () → DateTime
                                                                        // decodes the seven BCD registers 0x00–0x06
    bool failed = rtc.oscillatorFailed();                               // Query oscillator-fail flag, () → bool
                                                                        // true after the first power-up or a crystal dropout
    rtc.clearOscillatorFail();                                          // Clear oscillator-fail flag, () → void
                                                                        // read-modify-write of MINUTES bit 7
    rtc.stopOscillator();                                               // Stop the oscillator, () → void
                                                                        // STOP = 1, the clock no longer advances
    rtc.startOscillator();                                              // Start the oscillator, () → void
                                                                        // STOP = 0; 1 then 0 force-starts a fresh chip

    rtc.setCentury(true, 0);                                            // Write century bits, (enable, century=0) → void
                                                                        // CENT toggles when the year rolls 99 → 00
    bool centEn;
    uint8_t cent;
    rtc.getCentury(centEn, cent);                                       // Read century bits, () → (enabled, century_bit)

    rtc.setCalibration(12.2f);                                          // Set calibration, (ppm −126.5…+63.5) → bool
                                                                        // nearest step: CAL = 6, S = 0 → +12.21 ppm (slows the RTC)
    float ppm = rtc.getCalibration();                                   // Read calibration, () → float ppm

    rtc.setCalibrationOutput(1);                                        // Output test signal on IRQ, (hz 512|1|0=off) → bool
                                                                        // 1 Hz includes the ppm adjustment (SF key sequence for FTF)
    rtc.setCalibrationOutput(0);                                        // Turn the test signal off, (0) → bool
    rtc.setIrq(true);                                                   // Drive IRQ as a level, (level) → void
                                                                        // FT = 0, OUT = 1: open drain released (pull-up to VCC)

    rtc.enableTrickleCharge(false);                                     // Enable trickle charger, (fetBypass=false) → void
                                                                        // supercap only — never with a primary coin cell
    rtc.disableTrickleCharge();                                         // Disable trickle charger, () → void
                                                                        // TCHE = 0xA, TCH2 = 0, TCFE = 0

    int cfg1 = rtc.readRegister(0x07);                                  // Read raw register, (reg 0x00–0x09) → int (-1 out of range)
    rtc.writeRegister(0x07, (uint8_t)cfg1);                             // Write raw register, (reg 0x00–0x09, value) → bool
                                                                        // reserved bits of 0x08/0x09 are preserved

    print_dt(dt);
    out("oscillator_failed=%d century=(%d, %u) calibration %.2f ppm CAL_CFG1=0x%02X\n",
        failed ? 1 : 0, centEn ? 1 : 0, (unsigned)cent, (double)ppm, cfg1);
}

void setup() {
    Serial.begin(115200);
    Wire.begin();
    BQ32000Full rtc(connection);                                        // Create BQ32000 Full driver, (connection)
    run(rtc);
}

void loop() {
    delay(1000);
}
