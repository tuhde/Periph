#include <cstdio>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "PCF8566.h"

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env)       : 1;
    uint8_t addr = addr_env ? (uint8_t)strtol(addr_env, nullptr, 0) : 0x3E;
    I2CConnectionLinux connection(bus, addr);

    PCF8566Minimal lcd(connection);                           // Create PCF8566 driver, (connection) 1:4 mux, 1/3 bias, display on, RAM cleared

    // Four-digit counter, once per second.
    for (int n = 0; n < 20; n++) {
        int v = n;
        for (int pos = 3; pos >= 0; pos--) {
            lcd.set_digit_7seg(pos, PCF8566Minimal::SEVEN_SEG[v % 10]);  // Write one digit, (position 0–11, segments) → bool
            v /= 10;
        }
        usleep((1000) * 1000);
    }

    printf("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
