#if defined(__AVR__)
// The 8192-byte framebuffer does not fit an AVR board (the Mega has 8 KB of RAM in total).
void setup() {}
void loop() {}
#else
// SSD1327 minimal example: SSD1327 128 x 128 16-gray OLED, Arduino (3.3 V board)
// Wiring: SDA/SCL = the board's Wire pins (ESP32: TEST_SDA 8 / TEST_SCL 9); VDD = 3V3
// Module: 1.5" 128 x 128 16-gray OLED (SSD1327), I2C address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI); pull-ups 4.7 k to 3.3 V.
// Minimal use: a gray ramp, a border and a diagonal on the 128 x 128 panel.
#include <stdarg.h>
#include <stdio.h>
#include <Wire.h>
#include <Periph.h>

#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x3C
#endif

static void PRINT(const char* fmt, ...) {
    char buf[96];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    Serial.print(buf);
}
#define DELAY_MS(ms) delay(ms)

static void run(SSD1327Minimal& lcd) {
    lcd.clear();                                    // Clear framebuffer, (gray=0)
    for (int16_t x = 0; x < 128; x++) {
        for (int16_t y = 8; y < 24; y++)
            lcd.set_pixel(x, y, static_cast<uint8_t>(x >> 3));  // Set pixel, (x 0..127, y 0..127, gray=15)
        lcd.set_pixel(x, 0, 15);                    // Set pixel, (x 0..127, y 0..127, gray=15)
        lcd.set_pixel(x, 127, 15);                  // Set pixel, (x 0..127, y 0..127, gray=15)
        lcd.set_pixel(x, x, 10);                    // Set pixel, (x 0..127, y 0..127, gray=15)
    }
    for (int16_t y = 0; y < 128; y++) {
        lcd.set_pixel(0, y, 15);                    // Set pixel, (x 0..127, y 0..127, gray=15)
        lcd.set_pixel(127, y, 15);                  // Set pixel, (x 0..127, y 0..127, gray=15)
    }
    lcd.show();                                     // Send framebuffer to the display, ()
}

void setup() {
    Serial.begin(115200);
    delay(2000);
#if defined(ARDUINO_ARCH_ESP32)
    Wire.begin(TEST_SDA, TEST_SCL, 400000);
#else
    Wire.begin();
    Wire.setClock(400000);
#endif
    static I2CConnection conn(Wire, TEST_ADDR);     // Create I2C connection, (wire, addr=0x3C)
    static SSD1327Minimal lcd(conn);                 // Create SSD1327 driver, (connection, width=128, height=128, remap=0x00)
    if (!lcd.valid()) {
        PRINT("SSD1327 init failed\n");
        return;
    }
    run(lcd);
}

void loop() {}
#endif
