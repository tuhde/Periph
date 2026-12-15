// Blank or solid display? Check contrast (set_contrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
#include <stdio.h>
#include <cstdio>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "I2CCharLcdConnection.h"
#include "ST7032.h"

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env)       : 1;
    uint8_t addr = addr_env ? (uint8_t)strtol(addr_env, nullptr, 0) : 0x3E;
    I2CConnectionLinux connection(bus, addr);

    I2CCharLcdConnection link(connection);               // Create I2C character LCD link, (connection)
    ST7032Minimal lcd(link);                                 // Create ST7032 driver, (connection)

    lcd.print_at(0, 0, "Hello, world!");                      // Write text, (col, row, text) → void
    for (int seconds = 0; seconds < 10; seconds++) {
        char line[24];
        snprintf(line, sizeof(line), "Uptime %d s", seconds);
        lcd.print_at(0, 1, line);                             // Write text, (col, row, text) → void
        link.delay_ms(1000);                                  // Wait, (ms) → void
    }

    printf("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
