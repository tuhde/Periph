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
    TEA5767Full fm(connection, 100.0f);                        // Create TEA5767 driver, (connection, frequency_mhz=100.0 MHz)
                                                               // writes all five control bytes and waits for the tuning to settle

    fm.set_frequency(97.5f);                                   // Tune to frequency, (frequency_mhz MHz) → bool
                                                               // computes the PLL word and blocks until the ready flag is set
    print_mhz("frequency: ", fm.frequency());                  // Read tuned frequency, () → float MHz
                                                               // converts the chip's actual PLL word back to MHz

    fm.mute(true);                                             // Mute/unmute, (enable)
                                                               // enable=true mutes both channels
    fm.mute(false);

    float found;
    if (fm.seek(true, found)) {                                // Seek next station, (up=true, &frequency_mhz) → bool
                                                               // autonomous search; false means the band limit was reached
        print_mhz("seek: ", found);
    }

    fm.configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_32K, true,
                 TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID);
                                                               // Configure tuner, (band, clock, high_side_injection, de_emphasis, search_stop_level) → bool
                                                               // recomputes the PLL word and re-tunes to the current frequency

    fm.set_mono(false);                                        // Force mono/allow stereo, (enable)
                                                               // false lets the stereo decoder work
    fm.set_channel_mute(false, false);                         // Mute single channels, (left, right)
                                                               // a muted channel also forces mono
    fm.set_soft_mute(true);                                    // Soft mute on/off, (enable)
                                                               // attenuates the audio as the signal gets weak
    fm.set_high_cut_control(true);                             // High cut control on/off, (enable)
                                                               // narrows the audio bandwidth on weak signals
    fm.set_stereo_noise_cancel(true);                          // Stereo noise cancelling on/off, (enable)
                                                               // blends stereo to mono on weak signals

    fm.set_port(1, false);                                     // Drive software port, (port 1–2, high) → bool
                                                               // open-collector output; high=true releases the pin
    fm.set_search_indicator(true);                             // Ready flag on SWPORT1, (enable)
                                                               // SWPORT1 then goes HIGH when a tuning completes

    OUT("ready: %d\n", fm.is_ready());                        // Check ready flag, () → bool
                                                               // true once the last preset or search has completed
    OUT("band limit: %d\n", fm.band_limit_reached());         // Check band limit flag, () → bool
                                                               // true if a search ran into the band edge
    OUT("stereo: %d\n", fm.is_stereo());                      // Check stereo indicator, () → bool
                                                               // true if the station is received in stereo
    OUT("level: %d\n", fm.signal_level());                    // Read level ADC, () → uint8_t 0–15
                                                               // about 3 dB per step, no absolute scale
    OUT("IF count: 0x%02X\n", fm.if_counter());               // Read IF counter, () → uint8_t 0–127
                                                               // about 0x37 (225 kHz) when on tune
    TEA5767Status s = fm.read_status();                        // Read all status fields, () → TEA5767Status
                                                               // one 5-byte read: frequency_mhz, ready, band_limit, stereo, signal_level, if_counter
    print_mhz("status frequency: ", s.frequency_mhz);

    fm.standby(true);                                          // Enter/leave standby, (enable)
                                                               // low-current mode; the bus stays active
    DELAY_MS(1000);
    fm.standby(false);

    while (1) vTaskDelay(pdMS_TO_TICKS(1000));
}
