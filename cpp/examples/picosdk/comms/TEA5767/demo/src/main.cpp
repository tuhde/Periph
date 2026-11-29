#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "TEA5767.h"

#define OUT printf
#define DELAY_MS(ms) sleep_ms(ms)

// Prints a frequency in MHz as "ddd.dd" with integer formatting only
// (printk and some embedded printf builds have no float support).
static void print_mhz(const char* label, float mhz) {
    int centi = (int)(mhz * 100.0f + 0.5f);
    OUT("%s%d.%02d MHz\n", label, centi / 100, centi % 100);
}

int main(void) {
    stdio_init_all();
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x60);
    TEA5767Full fm(connection, 87.5f);                         // Create TEA5767 driver, (connection, frequency_mhz=87.5 MHz)

    // --- Scan the US/Europe band from the bottom ---
    // Each seek starts one 100 kHz step above the current station and stops on
    // the next one; false means the search ran into the top of the band.
    fm.configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_32K, true,
                 TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID);  // Configure tuner, (band, clock, high_side_injection, de_emphasis, search_stop_level) → bool
    fm.set_frequency(87.5f);                                   // Tune to frequency, (frequency_mhz MHz) → bool
    fm.mute(true);                                             // Mute/unmute, (enable)

    int count = 0;
    float best = 0.0f;
    int best_score = -1;
    float freq;
    while (fm.seek(true, freq)) {                              // Seek next station, (up=true, &frequency_mhz) → bool
        // --- Let the stereo decoder lock, then log the station ---
        // The IF counter should read about 0x37 (225 kHz); counts outside
        // 0x31-0x3E hint that the search stopped beside the carrier.
        DELAY_MS(200);
        TEA5767Status s = fm.read_status();                    // Read all status fields, () → TEA5767Status
        char bar[16];
        int i = 0;
        for (; i < s.signal_level && i < 15; i++) bar[i] = '#';
        bar[i] = '\0';
        int centi = (int)(freq * 100.0f + 0.5f);
        bool off_tune = s.if_counter < 0x31 || s.if_counter > 0x3E;
        OUT("%3d.%02d MHz  level %2d %-15s %-6s  IF 0x%02X%s\n", centi / 100, centi % 100,
            s.signal_level, bar, s.stereo ? "STEREO" : "mono", s.if_counter,
            off_tune ? "  off-tune?" : "");
        count++;
        int score = s.signal_level * 2 + (s.stereo ? 1 : 0);
        if (score > best_score) { best_score = score; best = freq; }
    }
    OUT("Scan complete: %d station(s) found\n", count);

    // --- Play the best station: strongest level, stereo wins ties ---
    if (count > 0) {
        fm.set_frequency(best);                                // Tune to frequency, (frequency_mhz MHz) → bool
        fm.mute(false);                                        // Mute/unmute, (enable)
        print_mhz("Now playing ", best);
    }

    while (true) sleep_ms(1000);
    return 0;
}
