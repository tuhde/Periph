#include <Wire.h>
#include <Periph.h>

I2CConnection connection(Wire, 0x60);

void setup() {
    Serial.begin(115200);
    Wire.begin();

    static TEA5767Full fm(connection, 100.0f);           // Create TEA5767 driver, (connection, frequency_mhz=100.0 MHz)
                                                          // writes all five control bytes and waits for the tuning to settle

    fm.set_frequency(97.5f);                              // Tune to frequency, (frequency_mhz MHz) → bool
                                                          // computes the PLL word and blocks until the ready flag is set
    Serial.println(fm.frequency(), 2);                    // Read tuned frequency, () → float MHz
                                                          // converts the chip's actual PLL word back to MHz

    fm.mute(true);                                        // Mute/unmute, (enable)
                                                          // enable=true mutes both channels
    fm.mute(false);

    float found;
    if (fm.seek(true, found)) {                           // Seek next station, (up=true, &frequency_mhz) → bool
                                                          // autonomous search; false means the band limit was reached
        Serial.println(found, 2);
    }

    fm.configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_32K, true,
                 TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID);
                                                          // Configure tuner, (band, clock, high_side_injection, de_emphasis, search_stop_level) → bool
                                                          // recomputes the PLL word and re-tunes to the current frequency

    fm.set_mono(false);                                   // Force mono/allow stereo, (enable)
                                                          // false lets the stereo decoder work
    fm.set_channel_mute(false, false);                    // Mute single channels, (left, right)
                                                          // a muted channel also forces mono
    fm.set_soft_mute(true);                               // Soft mute on/off, (enable)
                                                          // attenuates the audio as the signal gets weak
    fm.set_high_cut_control(true);                        // High cut control on/off, (enable)
                                                          // narrows the audio bandwidth on weak signals
    fm.set_stereo_noise_cancel(true);                     // Stereo noise cancelling on/off, (enable)
                                                          // blends stereo to mono on weak signals

    fm.set_port(1, false);                                // Drive software port, (port 1–2, high) → bool
                                                          // open-collector output; high=true releases the pin
    fm.set_search_indicator(true);                        // Ready flag on SWPORT1, (enable)
                                                          // SWPORT1 then goes HIGH when a tuning completes

    Serial.println(fm.is_ready());                        // Check ready flag, () → bool
                                                          // true once the last preset or search has completed
    Serial.println(fm.band_limit_reached());              // Check band limit flag, () → bool
                                                          // true if a search ran into the band edge
    Serial.println(fm.is_stereo());                       // Check stereo indicator, () → bool
                                                          // true if the station is received in stereo
    Serial.println(fm.signal_level());                    // Read level ADC, () → uint8_t 0–15
                                                          // about 3 dB per step, no absolute scale
    Serial.println(fm.if_counter(), HEX);                 // Read IF counter, () → uint8_t 0–127
                                                          // about 0x37 (225 kHz) when on tune
    TEA5767Status s = fm.read_status();                   // Read all status fields, () → TEA5767Status
                                                          // one 5-byte read: frequency_mhz, ready, band_limit, stereo, signal_level, if_counter
    Serial.println(s.frequency_mhz, 2);

    fm.standby(true);                                     // Enter/leave standby, (enable)
                                                          // low-current mode; the bus stays active
    delay(1000);
    fm.standby(false);
}

void loop() {}
