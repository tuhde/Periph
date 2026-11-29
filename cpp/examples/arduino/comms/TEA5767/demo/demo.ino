#include <Wire.h>
#include <Periph.h>

I2CConnection connection(Wire, 0x60);

void setup() {
    Serial.begin(115200);
    Wire.begin();

    static TEA5767Full fm(connection, 87.5f);            // Create TEA5767 driver, (connection, frequency_mhz=87.5 MHz)

    // --- Scan the US/Europe band from the bottom ---
    // Each seek starts one 100 kHz step above the current station and stops on
    // the next one; false means the search ran into the top of the band.
    fm.configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_32K, true,
                 TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID);  // Configure tuner, (band, clock, high_side_injection, de_emphasis, search_stop_level) → bool
    fm.set_frequency(87.5f);                              // Tune to frequency, (frequency_mhz MHz) → bool
    fm.mute(true);                                        // Mute/unmute, (enable)

    int count = 0;
    float best = 0.0f;
    int best_score = -1;
    float freq;
    while (fm.seek(true, freq)) {                         // Seek next station, (up=true, &frequency_mhz) → bool
        // --- Let the stereo decoder lock, then log the station ---
        // The IF counter should read about 0x37 (225 kHz); counts outside
        // 0x31-0x3E hint that the search stopped beside the carrier.
        delay(200);
        TEA5767Status s = fm.read_status();               // Read all status fields, () → TEA5767Status
        Serial.print(freq, 2);
        Serial.print(" MHz  level ");
        Serial.print(s.signal_level);
        Serial.print(' ');
        for (uint8_t i = 0; i < 15; i++) Serial.print(i < s.signal_level ? '#' : ' ');
        Serial.print(s.stereo ? " STEREO" : " mono  ");
        Serial.print("  IF 0x");
        Serial.print(s.if_counter, HEX);
        if (s.if_counter < 0x31 || s.if_counter > 0x3E) Serial.print("  off-tune?");
        Serial.println();
        count++;
        int score = s.signal_level * 2 + (s.stereo ? 1 : 0);
        if (score > best_score) { best_score = score; best = freq; }
    }
    Serial.print("Scan complete: ");
    Serial.print(count);
    Serial.println(" station(s) found");

    // --- Play the best station: strongest level, stereo wins ties ---
    if (count > 0) {
        fm.set_frequency(best);                           // Tune to frequency, (frequency_mhz MHz) → bool
        fm.mute(false);                                   // Mute/unmute, (enable)
        Serial.print("Now playing ");
        Serial.print(best, 2);
        Serial.println(" MHz");
    }
}

void loop() {}
