#include <cstdio>
#include <cstring>
#include <cmath>
#include <time.h>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Si4703.h"

static uint32_t now_ms() {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint32_t)(ts.tv_sec * 1000UL + ts.tv_nsec / 1000000L);
}

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env)       : 1;
    uint8_t addr = addr_env ? (uint8_t)strtol(addr_env, nullptr, 0) : 0x10;
    I2CConnectionLinux connection(bus, addr);

    Si4703Full fm(connection, 100.0f, 8);                                // Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=false) → Si4703Full
                                                                         // runs the initialization sequence (about 0.3 s) and tunes; check fm.found()

    fm.set_frequency(87.5f);                                             // Tune to the bottom of the band, (frequency_mhz) → bool
    if (fm.has_rds()) fm.enable_rds(true);                               // Enable RDS on a Si4703, (enable) → void

    float best = 0.0f;
    uint8_t best_rssi = 0;
    float freq;
    while (fm.seek(true, freq)) {                                        // Seek next station, (up=true, frequency_mhz) → bool — false at the band limit
        uint8_t rssi = fm.signal_strength();                             // Read RSSI, () → uint8_t dBuV
        bool stereo = fm.is_stereo();                                    // Stereo indicator, () → bool
        char name[9] = "        ";
        if (fm.has_rds()) {
            // Program service name: group 0A/0B, two characters per segment (block B bits 1:0)
            uint32_t start = now_ms();
            bool seen[4] = {false, false, false, false};
            while (now_ms() - start < 3000 && !(seen[0] && seen[1] && seen[2] && seen[3])) {
                uint16_t ba, bb, bc, bd;
                if (fm.read_rds_group(ba, bb, bc, bd)) {                 // Read raw RDS blocks, (a, b, c, d, max_errors=2) → bool
                    if ((bb >> 12) == 0) {
                        uint8_t seg = bb & 0x03;
                        name[seg * 2] = (char)(bd >> 8);
                        name[seg * 2 + 1] = (char)(bd & 0xFF);
                        seen[seg] = true;
                    }
                }
                usleep(40 * 1000);
            }
        }
        printf("%d kHz  RSSI=%u dBuV  %s  %s\n", (int)lroundf((freq) * 1000.0f), (unsigned)rssi, stereo ? "stereo" : "mono", name);
        if (rssi > best_rssi) { best_rssi = rssi; best = freq; }
    }

    if (best > 0.0f) {
        fm.set_volume(0);                                                // Set volume, (level 0-15) → void
        fm.set_frequency(best);
        for (uint8_t level = 0; level <= 10; level++) {   // fade in the strongest station
            fm.set_volume(level);
            usleep(200 * 1000);
        }
        printf("strongest: %d kHz\n", (int)lroundf((best) * 1000.0f));
    }
    fm.standby(true);                                                    // Power down, (enable, audio_high_impedance=false) → void
    return 0;
}
