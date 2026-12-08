#include <Periph.h>

#if defined(ARDUINO_ARCH_ESP32) && (CONFIG_IDF_TARGET_ESP32 || CONFIG_IDF_TARGET_ESP32S3)

static HUB75Pins wiring() {
    HUB75Pins pins;
#if CONFIG_IDF_TARGET_ESP32S3
    pins.r1 = 4;  pins.g1 = 5;  pins.b1 = 6;  pins.r2 = 7;  pins.g2 = 15; pins.b2 = 16;
    pins.a = 18;  pins.b = 8;   pins.c = 3;   pins.d = 42;  pins.e = 17;
    pins.clk = 41; pins.lat = 40; pins.oe = 2;
#else
    pins.r1 = 25; pins.g1 = 26; pins.b1 = 27; pins.r2 = 14; pins.g2 = 12; pins.b2 = 13;
    pins.a = 23;  pins.b = 19;  pins.c = 5;   pins.d = 17;  pins.e = 18;
    pins.clk = 16; pins.lat = 4; pins.oe = 15;
#endif
    return pins;
}

void setup() {}

void loop() {
    static HUB75ConnectionArduino connection(wiring());     // Create HUB75 connection, (pins, clockHz=10000000 Hz, enPin=nullptr)
    static HUB75PanelMinimal panel(connection);       // Create panel driver, (connection, width=64 px, height=32 px)

    panel.fill(255, 0, 0);                            // Fill the panel red, (r=0–255, g=0–255, b=0–255) → void
    delay(1000);
    panel.fill(0, 255, 0);                            // Fill the panel green, (r=0–255, g=0–255, b=0–255) → void
    delay(1000);
    panel.fill(0, 0, 255);                            // Fill the panel blue, (r=0–255, g=0–255, b=0–255) → void
    delay(1000);
    panel.off();                                      // Show black, () → void
    delay(1000);
}

#else

void setup() {
    Serial.begin(115200);
    Serial.println("HUB75 needs an ESP32 or ESP32-S3");
}

void loop() {}

#endif
