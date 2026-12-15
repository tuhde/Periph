#include <cstdio>
#include <cstring>
#include <cmath>
#include <time.h>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Si4703.h"

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env)       : 1;
    uint8_t addr = addr_env ? (uint8_t)strtol(addr_env, nullptr, 0) : 0x10;
    I2CConnectionLinux connection(bus, addr);

    Si4703Minimal fm(connection, 100.0f, 8);                             // Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=false) → Si4703Minimal
                                                                         // runs the initialization sequence (about 0.3 s) and tunes; check fm.found()

    while (true) {
        float freq;
        if (fm.seek(true, freq)) {                                       // Seek to next station, (up=true, frequency_mhz) → bool
                                                                         // false at the band limit (SF/BL); the chip stops there (SKMODE=1)
            printf("station %d kHz\n", (int)lroundf((freq) * 1000.0f));
        }
        usleep(3000 * 1000);
    }
    return 0;
}
