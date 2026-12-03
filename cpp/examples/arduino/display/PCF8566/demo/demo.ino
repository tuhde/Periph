#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x3E
#endif

#include <Arduino.h>
#include <Wire.h>
#include <Periph.h>

void setup() {
    Serial.begin(115200);
    delay(2000);
#if defined(ARDUINO_ARCH_ESP32)
    Wire.begin(TEST_SDA, TEST_SCL, 100000);
#else
    Wire.begin();                                    // other cores: board's default SDA/SCL
    Wire.setClock(100000);
#endif
    I2CConnection connection(Wire, TEST_ADDR);
    PCF8566Full lcd(connection);                              // Create PCF8566 driver, (connection)
    const uint8_t* seg = PCF8566Full::SEVEN_SEG;
    uint32_t clock_s = 12u * 3600u;                         // no RTC: the clock starts at 12.00.00

    // --- Clock: HH.MM.SS once per second ---
    // Six digits in 1:4 mode take one byte each (two RAM columns per digit), so
    // one write_raw() from address 0 updates the whole time in one transaction;
    // from the 11th second on, a "set" press is simulated: the chip blinks the
    // display at 1 Hz by itself while the host keeps updating the RAM.
    for (int i = 0; i < 15; i++) {
        if (i == 10) lcd.set_blink(PCF8566Full::BLINK_1_HZ);  // Set blinking, (frequency 0–3, alternate_bank=false) → bool
        uint32_t hms[3] = {(clock_s / 3600u) % 24u, (clock_s / 60u) % 60u, clock_s % 60u};
        uint8_t data[6];
        for (int k = 0; k < 3; k++) {
            data[2 * k] = seg[hms[k] / 10];
            data[2 * k + 1] = seg[hms[k] % 10] | (k < 2 ? PCF8566Full::SEG_DP : 0);  // decimal points as separators
        }
        lcd.write_raw(0, data, sizeof(data));                 // Write raw display data, (address 0–23, data, len) → bool
        clock_s++;
        delay(1000);
    }
    lcd.set_blink(PCF8566Full::BLINK_OFF);                    // Set blinking, (frequency 0–3, alternate_bank=false) → bool

    // --- Alternate-bank blinking in static mode ---
    // In static mode only RAM bit 0 drives BP0, so bank 1 (bit 2) is free for a
    // second image; with alternate-bank blinking the chip swaps the two banks
    // at the blink rate. Each byte covers eight segment outputs.
    lcd.set_mode(1, PCF8566Full::BIAS_1_2);                   // Set drive mode, (backplanes 1–4, bias=BIAS_1_3) → bool
    uint8_t cpb = lcd.columns_per_byte();                     // Columns per data byte, () → uint8_t
    (void)cpb;
    const uint8_t image_a[3] = {0x55, 0x55, 0x55};
    const uint8_t image_b[3] = {0xAA, 0xAA, 0xAA};
    lcd.set_bank(0, 0);                                       // Select RAM banks, (input_bank 0/1, output_bank 0/1) → bool
    lcd.write_raw(0, image_a, sizeof(image_a));               // Write raw display data, (address 0–23, data, len) → bool
    lcd.set_bank(1, 0);                                       // Select RAM banks, (input_bank 0/1, output_bank 0/1) → bool
    lcd.write_raw(0, image_b, sizeof(image_b));               // Write raw display data, (address 0–23, data, len) → bool
    lcd.set_blink(PCF8566Full::BLINK_1_HZ, true);             // Set blinking, (frequency 0–3, alternate_bank=false) → bool
    delay(5000);

    // --- Shut down: power-saving, blank, clear ---
    // Power-saving needs the slower 21–48 kHz clock; then the display is blanked
    // and the RAM cleared, leaving the chip ready for the next start.
    lcd.set_blink(PCF8566Full::BLINK_OFF);                    // Set blinking, (frequency 0–3, alternate_bank=false) → bool
    lcd.set_bank(0, 0);                                       // Select RAM banks, (input_bank 0/1, output_bank 0/1) → bool
    lcd.set_power_saving(true);                               // Set power-saving mode, (on) → void
    lcd.disable();                                            // Disable the display, () → void
    lcd.clear();                                              // Clear the display RAM, () → void

    Serial.println("===DONE: 0 passed, 0 failed===");
}

void loop() { delay(1000); }
