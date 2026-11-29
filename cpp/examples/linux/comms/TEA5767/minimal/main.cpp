#include <cstdio>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "TEA5767.h"

#define OUT printf
#define DELAY_MS(ms) usleep((ms) * 1000)

// Prints a frequency in MHz as "ddd.dd" with integer formatting only
// (printk and some embedded printf builds have no float support).
static void print_mhz(const char* label, float mhz) {
    int centi = (int)(mhz * 100.0f + 0.5f);
    OUT("%s%d.%02d MHz\n", label, centi / 100, centi % 100);
}

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env)       : 1;
    uint8_t addr = addr_env ? (uint8_t)strtol(addr_env, nullptr, 0) : 0x60;
    I2CConnectionLinux connection(bus, addr);
    TEA5767Minimal fm(connection, 100.0f);                     // Create TEA5767 driver, (connection, frequency_mhz=100.0 MHz)

    while (true) {
        float freq;
        if (fm.seek(true, freq)) {                             // Seek next station, (up=true, &frequency_mhz) → bool
            print_mhz("Station: ", freq);
        } else {
            fm.set_frequency(87.5f);                           // Tune to frequency, (frequency_mhz MHz) → bool
        }
        DELAY_MS(3000);
    }
    return 0;
}
