#include <cstdio>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "PCF8577C.h"

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env)       : 1;
    uint8_t addr = addr_env ? (uint8_t)strtol(addr_env, nullptr, 0) : 0x3A;
    I2CConnectionLinux connection(bus, addr);

    PCF8577CMinimal lcd(connection);                        // Create PCF8577C driver, (connection)

    for (int s = 1; s <= 32; s++) {
        lcd.set_segment(s, true);           // Set segment, (segment 1–32, on=true) → bool
        usleep((100) * 1000);
        lcd.set_segment(s, false);          // Set segment, (segment 1–32, on=true) → bool
    }
    lcd.clear();                            // Clear display, () → void

    printf("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
