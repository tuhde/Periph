#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "TEA5767.h"

#define OUT printf
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))

// Prints a frequency in MHz as "ddd.dd" with integer formatting only
// (printk and some embedded printf builds have no float support).
static void print_mhz(const char* label, float mhz) {
    int centi = (int)(mhz * 100.0f + 0.5f);
    OUT("%s%d.%02d MHz\n", label, centi / 100, centi % 100);
}

extern "C" void app_main(void) {
    i2c_master_bus_config_t bus_cfg = {};
    bus_cfg.i2c_port = I2C_NUM_0;
    bus_cfg.sda_io_num = static_cast<gpio_num_t>(21);
    bus_cfg.scl_io_num = static_cast<gpio_num_t>(22);
    bus_cfg.clk_source = I2C_CLK_SRC_DEFAULT;
    bus_cfg.glitch_ignore_cnt = 7;
    bus_cfg.flags.enable_internal_pullup = true;
    i2c_master_bus_handle_t bus;
    i2c_new_master_bus(&bus_cfg, &bus);

    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = 0x60;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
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

    while (1) vTaskDelay(pdMS_TO_TICKS(1000));
}
