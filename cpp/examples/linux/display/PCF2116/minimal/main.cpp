#include <cstdio>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "PCF2116.h"

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env)       : 1;
    uint8_t addr = addr_env ? (uint8_t)strtol(addr_env, nullptr, 0) : 0x3A;
    I2CConnectionLinux connection(bus, addr);

    PCF2116Minimal lcd(connection);                           // Create PCF2116 driver, (connection) 2 x 24, display on, cursor off

    lcd.print_at(0, 0, "Hello, Periph!");                     // Write text, (col, row, text) → void
    lcd.print_at(0, 1, "PCF2116 2 x 24");                     // Write text, (col, row, text) → void

    printf("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
