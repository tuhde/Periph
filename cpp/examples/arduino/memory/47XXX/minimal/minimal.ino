#include <Arduino.h>
#include <Wire.h>
#include <Periph.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>

#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x50
#endif

I2CConnection connection(Wire, TEST_ADDR, nullptr, nullptr, 2);   // 2-byte SRAM address
EERAM47XXXMinimal ram(connection);                                    // Create 47XXX driver, (connection, size=512) → void

static void say(const char* fmt, ...) {
    char b[96];
    va_list a;
    va_start(a, fmt);
    vsnprintf(b, sizeof(b), fmt, a);
    va_end(a);
    Serial.print(b);
}

void setup() {
    Serial.begin(115200);
    delay(2000);
#if defined(ESP32)
    Wire.begin(TEST_SDA, TEST_SCL, 400000);
#else
    Wire.begin();
    Wire.setClock(400000);
#endif
}

uint8_t counter = 0;

void loop() {
    ram.write_byte(0x0000, counter);                                        // Write a single byte, (address 0–size-1, value 0–255) → bool
    uint8_t value = ram.read_byte(0x0000);                                  // Read a single byte, (address 0–size-1) → uint8_t
    say("Stored: %u\n", (unsigned)value);
    counter++;
    delay(1000);
}
