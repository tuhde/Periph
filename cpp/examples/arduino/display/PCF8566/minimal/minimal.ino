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
    PCF8566Minimal lcd(connection);                           // Create PCF8566 driver, (connection) 1:4 mux, 1/3 bias, display on, RAM cleared

    // Four-digit counter, once per second.
    for (int n = 0; n < 20; n++) {
        int v = n;
        for (int pos = 3; pos >= 0; pos--) {
            lcd.set_digit_7seg(pos, PCF8566Minimal::SEVEN_SEG[v % 10]);  // Write one digit, (position 0–11, segments) → bool
            v /= 10;
        }
        delay(1000);
    }

    Serial.println("===DONE: 0 passed, 0 failed===");
}

void loop() { delay(1000); }
