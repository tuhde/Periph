#include <Wire.h>
#include <Periph.h>

I2CConnection connection(Wire, 0x10);

void setup() {
    Serial.begin(115200);
    delay(2000);
    Wire.begin();
    char line[96];
    (void)line;

    Si4703Minimal fm(connection, 100.0f, 8);                             // Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=false) → Si4703Minimal
                                                                         // runs the initialization sequence (about 0.3 s) and tunes; check fm.found()

    while (true) {
        float freq;
        if (fm.seek(true, freq)) {                                       // Seek to next station, (up=true, frequency_mhz) → bool
                                                                         // false at the band limit (SF/BL); the chip stops there (SKMODE=1)
            snprintf(line, sizeof(line), "station %d kHz\n", (int)lroundf((freq) * 1000.0f)); Serial.print(line);
        }
        delay(3000);
    }
}

void loop() {
}
