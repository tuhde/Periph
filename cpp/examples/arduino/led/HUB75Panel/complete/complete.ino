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

static void run() {
    static HUB75ConnectionArduino connection(wiring());     // Create HUB75 connection, (pins, clockHz=10000000 Hz, enPin=nullptr)

    HUB75Arrangement arrangement;                     // Describe the grid, (panelsX=1, panelsY=1, chainStart=kTopRight,
    arrangement.panelsX = 1;                          //  chainOrder=kProgressive, rotation=0 °, pixelMap=nullptr)
    arrangement.panelsY = 1;
    arrangement.chainStart = HUB75ChainStart::kTopRight;
    arrangement.chainOrder = HUB75ChainOrder::kProgressive;
    arrangement.rotation = 0;
    HUB75PanelConfig settings;                        // Panel settings, (scan=height/2, invertClk=false, blankingNs=400 ns,
    settings.gain = HUB75Rgb(1.0f, 0.9f, 0.8f);       //  maxClockHz=25000000 Hz, bitDepth=8, gamma=2.2, gain=1.0,
    settings.dither = HUB75Dither::kOrdered;          //  dither=kNone, brightness=255, minRefreshHz=100 Hz)
    settings.brightness = 128;

    static HUB75PanelFull panel(connection, 64, 32, arrangement, settings);  // Create panel driver, (connection, width=64 px, height=32 px, arrangement, settings)
                                                      // configures the panel and starts the refresh
    if (!panel.valid()) {                             // Check construction, () → bool
                                                      // false for rejected settings or no memory
        Serial.println("panel setup failed");
        return;
    }
    const int w = panel.width();                      // Read canvas width, () → px
                                                      // width of the whole grid after rotation
    const int h = panel.height();                     // Read canvas height, () → px
                                                      // height of the whole grid after rotation
    Serial.print(w);
    Serial.print(" x ");
    Serial.println(h);

    panel.fill(0, 0, 40);                             // Fill and show, (r, g, b) → void
                                                      // the only drawing call that shows at once
    delay(1000);
    panel.setPixel(0, 0, 255, 255, 255);              // Set one pixel, (x px, y px, r, g, b) → void
                                                      // changes only the buffer
    const HUB75Color color = panel.getPixel(0, 0);    // Read one pixel, (x px, y px) → HUB75Color
                                                      // returns what the buffer holds
    panel.fillRect(8, 8, 16, 8, color.r, 0, 0);       // Fill a rectangle, (x, y, w, h px, r, g, b) → void
                                                      // clipped to the canvas
    static uint8_t image[8 * 8 * 3];
    for (int i = 0; i < 8 * 8; i++) image[3 * i + 1] = 255;
    panel.blit(32, 8, 8, 8, image, sizeof(image));    // Copy an image, (x, y, w, h px, data RGB888, len bytes) → bool
                                                      // len must be w * h * 3
    panel.show();                                     // Show the buffer, () → void
                                                      // the connection swaps without tearing
    panel.waitFrame();                                // Wait for the swap, () → void
                                                      // returns when the new frame is on the panel
    delay(1000);

    for (int i = 0; i < w; i++) {
        panel.scroll(1, 0);                           // Shift the picture, (dx px, dy px) → void
                                                      // wraps around the edges
        panel.show();                                 // Show the buffer, () → void
        panel.waitFrame();                            // Wait for the swap, () → void
    }

    panel.setBrightness(32);                          // Dim the panel, (level 0–255) → void
                                                      // acts without show()
    delay(1000);
    if (!panel.ok()) Serial.println("panel error");            // Check the last operation, () → bool
                                                      // false after a failed call
    panel.off();                                      // Show black, () → void
                                                      // fills the whole canvas
    panel.close();                                    // Release the connection, () → void
                                                      // stops the refresh and darkens the panel
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    run();
}

void loop() {}

#else

void setup() {
    Serial.begin(115200);
    Serial.println("HUB75 needs an ESP32 or ESP32-S3");
}

void loop() {}

#endif
