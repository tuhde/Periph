// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
#include <stdio.h>
#include <cstdio>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "PCF8574CharLcdConnection.h"
#include "HD44780.h"

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env)       : 1;
    uint8_t addr = addr_env ? (uint8_t)strtol(addr_env, nullptr, 0) : 0x27;
    I2CConnectionLinux connection(bus, addr);

    PCF8574CharLcdConnection link(connection);               // Create backpack link, (connection, pins={rs 0, rw 1, e 2, backlight 3, d4..d7 4..7})
    HD44780Minimal lcd(link);                                 // Create HD44780 driver, (connection, columns=16, rows=2, rom=ROM_A00)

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
