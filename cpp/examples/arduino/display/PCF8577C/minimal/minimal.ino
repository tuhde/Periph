#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x3A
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
    PCF8577CMinimal lcd(connection);                        // Create PCF8577C driver, (connection)

    for (int s = 1; s <= 32; s++) {
        lcd.set_segment(s, true);           // Set segment, (segment 1–32, on=true) → bool
        delay(100);
        lcd.set_segment(s, false);          // Set segment, (segment 1–32, on=true) → bool
    }
    lcd.clear();                            // Clear display, () → void

    Serial.println("===DONE: 0 passed, 0 failed===");
}

void loop() { delay(1000); }
