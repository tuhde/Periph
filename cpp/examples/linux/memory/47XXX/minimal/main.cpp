#include <cstdio>
#include <cstdlib>
#include <cstdint>
#include <cstring>
#include <ctime>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "47XXX.h"

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env)       : 1;
    uint8_t addr = addr_env ? (uint8_t)strtol(addr_env, nullptr, 0) : 0x50;
    I2CConnectionLinux connection(bus, addr, nullptr, nullptr, 2);          // Create SRAM connection, (bus, addr, int=null, en=null, reg_bytes=2)
    EERAM47XXXMinimal ram(connection);                                    // Create 47XXX driver, (connection, size=512) → void
    uint8_t counter = 0;
    while (true) {
        ram.write_byte(0x0000, counter);                                        // Write a single byte, (address 0–size-1, value 0–255) → bool
        uint8_t value = ram.read_byte(0x0000);                                  // Read a single byte, (address 0–size-1) → uint8_t
        printf("Stored: %u\n", (unsigned)value);
        counter++;
        usleep(1000000);
    }
    return 0;
}
