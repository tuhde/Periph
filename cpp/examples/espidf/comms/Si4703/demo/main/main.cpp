// Auto-generated ESP-IDF example for Si4703 (Demo).
// Mirrors the Arduino Si4703_Demo example using the
// I2CConnectionESPIDF connection.

#include <stdio.h>
#include <string.h>
#include <math.h>
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Si4703.h"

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
    dev_cfg.device_address = 0x10;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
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
            uint32_t start = (uint32_t)(esp_timer_get_time() / 1000);
            bool seen[4] = {false, false, false, false};
            while ((uint32_t)(esp_timer_get_time() / 1000) - start < 3000 && !(seen[0] && seen[1] && seen[2] && seen[3])) {
                uint16_t ba, bb, bc, bd;
                if (fm.read_rds_group(ba, bb, bc, bd)) {                 // Read raw RDS blocks, (a, b, c, d, max_errors=2) → bool
                    if ((bb >> 12) == 0) {
                        uint8_t seg = bb & 0x03;
                        name[seg * 2] = (char)(bd >> 8);
                        name[seg * 2 + 1] = (char)(bd & 0xFF);
                        seen[seg] = true;
                    }
                }
                vTaskDelay(pdMS_TO_TICKS(40));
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
            vTaskDelay(pdMS_TO_TICKS(200));
        }
        printf("strongest: %d kHz\n", (int)lroundf((best) * 1000.0f));
    }
    fm.standby(true);                                                    // Power down, (enable, audio_high_impedance=false) → void
}
