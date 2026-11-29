#include <Wire.h>
#include <Periph.h>

I2CConnection connection(Wire, 0x60);
TEA5767Minimal* fm = nullptr;

void setup() {
    Serial.begin(115200);
    Wire.begin();
    static TEA5767Minimal radio(connection, 100.0f);      // Create TEA5767 driver, (connection, frequency_mhz=100.0 MHz)
    fm = &radio;
}

void loop() {
    float freq;
    if (fm->seek(true, freq)) {                           // Seek next station, (up=true, &frequency_mhz) → bool
        Serial.print(freq, 2);
        Serial.println(" MHz");
    } else {
        fm->set_frequency(87.5f);                         // Tune to frequency, (frequency_mhz MHz) → bool
    }
    delay(3000);
}
