// SSD1327 minimal example: SSD1327 128 x 128 16-gray OLED, Raspberry Pi (Linux GCC)
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1); VDD = 3V3
// Module: 1.5" 128 x 128 16-gray OLED (SSD1327), I2C address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI); pull-ups 4.7 k to 3.3 V.
// Minimal use: a gray ramp, a border and a diagonal on the 128 x 128 panel.
#include <cstdio>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "SSD1327.h"

#define PRINT std::printf
#define DELAY_MS(ms) usleep((ms) * 1000u)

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

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env) : 1;
    uint8_t addr = addr_env ? static_cast<uint8_t>(strtol(addr_env, nullptr, 0)) : 0x3C;
    I2CConnectionLinux conn(bus, addr);             // Create I2C connection, (bus=1, addr=0x3C)
    static SSD1327Minimal lcd(conn);                 // Create SSD1327 driver, (connection, width=128, height=128, remap=0x00)
    if (!lcd.valid()) {
        PRINT("SSD1327 init failed\n");
        return 1;
    }
    run(lcd);
    return 0;
}
