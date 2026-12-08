#include <stdio.h>
#include <pico/stdlib.h>
#include "HUB75ConnectionPicoSDK.h"
#include "HUB75Panel.h"

static HUB75Pins wiring() {
    HUB75Pins pins;
    // R1..B2 on GP0-5, A-E on GP6-10, CLK GP11, LAT GP12, OE GP13.
    pins.r1 = 0; pins.g1 = 1; pins.b1 = 2; pins.r2 = 3; pins.g2 = 4; pins.b2 = 5;
    pins.a = 6; pins.b = 7; pins.c = 8; pins.d = 9; pins.e = 10;
    pins.clk = 11; pins.lat = 12; pins.oe = 13;
    return pins;
}

static void run() {
    static HUB75ConnectionPicoSDK connection(wiring());     // Create HUB75 connection, (pins, clockHz=10000000 Hz, enPin=nullptr)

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
        puts("panel setup failed");
        return;
    }
    const int w = panel.width();                      // Read canvas width, () → px
                                                      // width of the whole grid after rotation
    const int h = panel.height();                     // Read canvas height, () → px
                                                      // height of the whole grid after rotation
    printf("canvas %d x %d\n", w, h);

    panel.fill(0, 0, 40);                             // Fill and show, (r, g, b) → void
                                                      // the only drawing call that shows at once
    sleep_ms(1000);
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
    sleep_ms(1000);

    for (int i = 0; i < w; i++) {
        panel.scroll(1, 0);                           // Shift the picture, (dx px, dy px) → void
                                                      // wraps around the edges
        panel.show();                                 // Show the buffer, () → void
        panel.waitFrame();                            // Wait for the swap, () → void
    }

    panel.setBrightness(32);                          // Dim the panel, (level 0–255) → void
                                                      // acts without show()
    sleep_ms(1000);
    if (!panel.ok()) puts("panel error");            // Check the last operation, () → bool
                                                      // false after a failed call
    panel.off();                                      // Show black, () → void
                                                      // fills the whole canvas
    panel.close();                                    // Release the connection, () → void
                                                      // stops the refresh and darkens the panel
}

int main(void) {
    stdio_init_all();
    sleep_ms(2000);

    run();
    while (true) sleep_ms(1000);
}
