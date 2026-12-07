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

// Size of one panel and the arrangement of the grid, as seen from the front.
static const uint16_t kWidth = 64;
static const uint16_t kHeight = 32;
static const uint16_t kPanelsX = 1;
static const uint16_t kPanelsY = 1;
static const HUB75ChainStart kChainStart = HUB75ChainStart::kTopRight;
static const HUB75ChainOrder kChainOrder = HUB75ChainOrder::kProgressive;
static const uint16_t kRotation = 0;

static HUB75Arrangement arrangement() {
    HUB75Arrangement a;
    a.panelsX = kPanelsX;
    a.panelsY = kPanelsY;
    a.chainStart = kChainStart;
    a.chainOrder = kChainOrder;
    a.rotation = kRotation;
    return a;
}

static HUB75PanelConfig settings(HUB75Dither dither) {
    HUB75PanelConfig s;
    s.dither = dither;
    s.brightness = 128;
    return s;
}

/** Chain position of the panel that shows canvas pixel (x, y). */
static int chainPosition(int x, int y) {
    const int gridWidth = kPanelsX * kWidth;
    const int gridHeight = kPanelsY * kHeight;
    int gx = x, gy = y;
    if (kRotation == 90) { gx = gridWidth - 1 - y; gy = x; }
    if (kRotation == 180) { gx = gridWidth - 1 - x; gy = gridHeight - 1 - y; }
    if (kRotation == 270) { gx = y; gy = gridHeight - 1 - x; }
    const int column = gx / kWidth;
    int row = gy / kHeight;
    if (kChainStart == HUB75ChainStart::kBottomRight ||
        kChainStart == HUB75ChainStart::kBottomLeft) row = kPanelsY - 1 - row;
    bool fromRight = kChainStart == HUB75ChainStart::kTopRight ||
                     kChainStart == HUB75ChainStart::kBottomRight;
    if (kChainOrder == HUB75ChainOrder::kSerpentine && (row & 1)) fromRight = !fromRight;
    return row * kPanelsX + (fromRight ? kPanelsX - 1 - column : column);
}

static void darkGradient(HUB75PanelFull& panel) {
    for (int x = 0; x < panel.width(); x++) {                          // Read canvas width, () → px
        const int value = x * 63 / (panel.width() - 1);                // Read canvas width, () → px
        panel.fillRect(x, 0, 1, panel.height(), value, value, value);  // Fill a rectangle, (x, y, w, h px, r, g, b) → void
    }
    panel.show();                                                      // Show the buffer, () → void
    sleep_ms(5000);
}

static void run() {
    {
        HUB75ConnectionPicoSDK connection(wiring());                  // Create HUB75 connection, (pins, clockHz=10000000 Hz, enPin=nullptr)
        HUB75PanelFull panel(connection, kWidth, kHeight,       // Create panel driver, (connection, width px, height px, arrangement, settings)
                             arrangement(), settings(HUB75Dither::kNone));
        if (!panel.valid()) {                                   // Check construction, () → bool
            puts("panel setup failed");
            return;
        }

        // --- Orientation check ---
        // Every panel gets a red marker in its top left corner and one white
        // square per chain position plus one. A marker elsewhere or a wrong
        // count shows a wrong arrangement or a panel mounted the wrong way round.
        const bool turned = kRotation == 90 || kRotation == 270;
        const int cellWidth = turned ? kHeight : kWidth;
        const int cellHeight = turned ? kWidth : kHeight;
        for (int top = 0; top < panel.height(); top += cellHeight) {     // Read canvas height, () → px
            for (int left = 0; left < panel.width(); left += cellWidth) {  // Read canvas width, () → px
                panel.fillRect(left, top, 4, 4, 255, 0, 0);     // Fill a rectangle, (x, y, w, h px, r, g, b) → void
                const int perLine = cellWidth / 4;
                for (int i = 0; i <= chainPosition(left, top); i++) {
                    panel.fillRect(left + 4 * (i % perLine),    // Fill a rectangle, (x, y, w, h px, r, g, b) → void
                                   top + 6 + 4 * (i / perLine), 2, 2, 255, 255, 255);
                }
            }
        }
        panel.show();                                           // Show the buffer, () → void
        sleep_ms(5000);

        // --- Dark gradient without dithering ---
        // The lowest quarter of the input range is where gamma 2.2 rounds many
        // values to black.
        darkGradient(panel);
        panel.close();                                          // Release the connection, () → void
    }

    // --- Dark gradient with ordered dithering ---
    // Dithering is fixed at start, so this needs a new connection and driver.
    HUB75ConnectionPicoSDK connection(wiring());                      // Create HUB75 connection, (pins, clockHz=10000000 Hz, enPin=nullptr)
    HUB75PanelFull panel(connection, kWidth, kHeight,           // Create panel driver, (connection, width px, height px, arrangement, settings)
                         arrangement(), settings(HUB75Dither::kOrdered));
    darkGradient(panel);

    // --- Bouncing square ---
    // The square crosses every panel border; waitFrame() paces the animation to
    // the panel refresh, so no frame is skipped.
    panel.fill(0, 0, 0);                                        // Fill and show, (r, g, b) → void
    const int size = 8;
    int x = 0, y = 0, dx = 1, dy = 1;
    for (int i = 0; i < 1000; i++) {
        panel.fillRect(x, y, size, size, 0, 0, 0);              // Fill a rectangle, (x, y, w, h px, r, g, b) → void
        if (x + dx < 0 || x + dx > panel.width() - size) dx = -dx;    // Read canvas width, () → px
        if (y + dy < 0 || y + dy > panel.height() - size) dy = -dy;   // Read canvas height, () → px
        x += dx;
        y += dy;
        panel.fillRect(x, y, size, size, 0, 160, 255);          // Fill a rectangle, (x, y, w, h px, r, g, b) → void
        panel.show();                                           // Show the buffer, () → void
        panel.waitFrame();                                      // Wait for the swap, () → void
    }

    panel.off();                                                // Show black, () → void
    panel.close();                                              // Release the connection, () → void
}

int main(void) {
    stdio_init_all();
    sleep_ms(2000);

    run();
    while (true) sleep_ms(1000);
}
