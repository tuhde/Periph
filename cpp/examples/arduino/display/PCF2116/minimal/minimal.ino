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
    PCF2116Minimal lcd(connection);                           // Create PCF2116 driver, (connection) 2 x 24, display on, cursor off

    lcd.print_at(0, 0, "Hello, Periph!");                     // Write text, (col, row, text) → void
    lcd.print_at(0, 1, "PCF2116 2 x 24");                     // Write text, (col, row, text) → void

    Serial.println("===DONE: 0 passed, 0 failed===");
}

void loop() { delay(1000); }
