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

int main(void) {
    stdio_init_all();
    sleep_ms(2000);

    static HUB75ConnectionPicoSDK connection(wiring());     // Create HUB75 connection, (pins, clockHz=10000000 Hz, enPin=nullptr)
    static HUB75PanelMinimal panel(connection);       // Create panel driver, (connection, width=64 px, height=32 px)

    while (true) {
        panel.fill(255, 0, 0);                            // Fill the panel red, (r=0–255, g=0–255, b=0–255) → void
        sleep_ms(1000);
        panel.fill(0, 255, 0);                            // Fill the panel green, (r=0–255, g=0–255, b=0–255) → void
        sleep_ms(1000);
        panel.fill(0, 0, 255);                            // Fill the panel blue, (r=0–255, g=0–255, b=0–255) → void
        sleep_ms(1000);
        panel.off();                                      // Show black, () → void
        sleep_ms(1000);
    }
}
