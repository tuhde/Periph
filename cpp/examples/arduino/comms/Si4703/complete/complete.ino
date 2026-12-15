#include <Wire.h>
#include <Periph.h>

I2CConnection connection(Wire, 0x10);

static void on_irq(uint8_t status) {
    (void)status;     // keep short: read registers only (see Si4703Full::SOURCE_*)
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    OutputPinArduino rst_pin(9);                                         // Create RST pin, (pin=9) — active low
    Wire.begin();
    char line[96];
    (void)line;

    Si4703Full::reset_2wire(rst_pin);                                    // Reset into 2-wire mode, (rst, sdio=nullptr) → void — static; method 2 wiring (GPIO1/GPIO3 strapped high)
                                                                         // with SDIO driven too (method 1) call it before the I2C bus is created
    Si4703Full fm(connection, 100.0f, 8);                                // Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=false) → Si4703Full
                                                                         // runs the initialization sequence (about 0.3 s) and tunes; check fm.found()

    bool ok = fm.found();                                                // Initialization check, () → bool — false if DEVICEID is not 0x1242
    snprintf(line, sizeof(line), "found=%d\n", ok ? 1 : 0); Serial.print(line);
    fm.set_frequency(97.5f);                                             // Tune to frequency, (frequency_mhz) → bool — nearest channel; false outside the band
    float f = fm.frequency();                                            // Read tuned frequency, () → float MHz
    snprintf(line, sizeof(line), "tuned %d kHz\n", (int)lroundf((f) * 1000.0f)); Serial.print(line);
    fm.set_volume(10);                                                   // Set volume, (level 0-15) → void
    fm.mute(false);                                                      // Mute/unmute, (enable) → void
    float next;
    bool found_station = fm.seek(true, next);                            // Seek next station, (up=true, frequency_mhz) → bool
    (void)found_station;

    fm.configure(Si4703Full::BAND_US_EUROPE, Si4703Full::SPACE_100K, 50, false); // Configure tuner, (band, space, de_emphasis_us=50, seek_wrap=false) → void
                                                                         // re-tunes to the current frequency, limited to the new band
    fm.configure_seek(25, 4, 8);                                         // Set seek qualifiers, (threshold 0-127, snr 0-7, impulse 0-15) → void
    fm.set_mono(false);                                                  // Force mono/allow stereo, (enable) → void
    fm.set_softmute(true, 0, 0);                                         // Configure soft mute, (enable, rate 0-3, attenuation 0-3) → void
    fm.set_extended_volume_range(false);                                 // Lower the volume range by 30 dB, (enable) → void
    fm.set_stereo_blend(0);                                              // Stereo/mono blend range, (range 0-3) → void
    fm.set_agc(true);                                                    // Enable the AGC, (enable) → void
    fm.set_gpio(1, Si4703Full::GPIO_HIGH_Z);                             // Configure GPIO1..3, (pin, mode) → void

    uint8_t rssi = fm.signal_strength();                                 // Read RSSI, () → uint8_t dBuV 0-75
    bool stereo = fm.is_stereo();                                        // Stereo indicator, () → bool
    bool station = fm.is_station();                                      // Real station?, () → bool
    snprintf(line, sizeof(line), "rssi=%u stereo=%d station=%d\n", (unsigned)rssi, stereo ? 1 : 0, station ? 1 : 0); Serial.print(line);
    uint8_t part_dev, part_rev, part_fw;
    fm.part_info(part_dev, part_rev, part_fw);                           // Part identification, (device, revision, firmware) → void — device 1 = Si4702, 9 = Si4703
    snprintf(line, sizeof(line), "device=%u revision=%u firmware=%u\n", (unsigned)part_dev, (unsigned)part_rev, (unsigned)part_fw); Serial.print(line);

    if (fm.has_rds()) {                                                  // Si4703 only, () → bool
        fm.enable_rds(true);                                             // Enable RDS, (enable) → void
        delay(1000);
        bool sync = fm.rds_synchronized();                               // RDS synchronised, () → bool
        bool ready = fm.rds_ready();                                     // RDS group ready, () → bool
        uint16_t ba, bb, bc, bd;
        if (fm.read_rds_group(ba, bb, bc, bd, 2)) {                      // Read raw RDS blocks, (a, b, c, d, max_errors=2) → bool
            snprintf(line, sizeof(line), "group B=%04X\n", (unsigned)bb); Serial.print(line);
        }
        (void)sync; (void)ready;
    }

    fm.enable_interrupt(Si4703Full::SOURCE_SEEK_TUNE_COMPLETE);          // Enable GPIO2 interrupt, (source) → void
    uint8_t pending = fm.poll_interrupt();                               // Pending sources, () → uint8_t SOURCE_* bits
    (void)pending;
    fm.on_interrupt(on_irq);                                             // Subscribe, (callback(uint8_t status)) → void — falling edge on connection.intPin() (none wired here)
    fm.off_interrupt();                                                  // Unsubscribe, () → void
    fm.disable_interrupt(Si4703Full::SOURCE_SEEK_TUNE_COMPLETE);         // Disable interrupt, (source) → void

    fm.standby(true, false);                                             // Power down, (enable, audio_high_impedance=false) → void
    delay(10);
    fm.standby(false);                                                   // Power up and re-tune, (enable=false) → void
}

void loop() {
}
