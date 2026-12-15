#include <cstdio>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "PCF2119.h"

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env)       : 1;
    uint8_t addr = addr_env ? (uint8_t)strtol(addr_env, nullptr, 0) : 0x3A;
    I2CConnectionLinux connection(bus, addr);

    // vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
    // (a board without external supply shows nothing while vlcd is 0).
    PCF2119Minimal lcd(connection, 2119, 'A', 5.0f);           // Create PCF2119 driver, (connection, variant=2119, charset='A', vlcd=0 V) 2 x 16, display on, cursor off

    lcd.print_at(0, 0, "Hello, Periph!");                      // Write text, (col, row, text) → void
    lcd.print_at(0, 1, "PCF2119 2 x 16");                      // Write text, (col, row, text) → void

    printf("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
