#include <stdio.h>
#include <string.h>
#include <math.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Si4703.h"

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x10);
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
            uint32_t start = to_ms_since_boot(get_absolute_time());
            bool seen[4] = {false, false, false, false};
            while (to_ms_since_boot(get_absolute_time()) - start < 3000 && !(seen[0] && seen[1] && seen[2] && seen[3])) {
                uint16_t ba, bb, bc, bd;
                if (fm.read_rds_group(ba, bb, bc, bd)) {                 // Read raw RDS blocks, (a, b, c, d, max_errors=2) → bool
                    if ((bb >> 12) == 0) {
                        uint8_t seg = bb & 0x03;
                        name[seg * 2] = (char)(bd >> 8);
                        name[seg * 2 + 1] = (char)(bd & 0xFF);
                        seen[seg] = true;
                    }
                }
                sleep_ms(40);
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
            sleep_ms(200);
        }
        printf("strongest: %d kHz\n", (int)lroundf((best) * 1000.0f));
    }
    fm.standby(true);                                                    // Power down, (enable, audio_high_impedance=false) → void
    return 0;
}
