// IL3820 demo example: IL3820 e-paper panel (128 x 296, believed), Arduino (AVR boards run a 128 x 96 window to fit their 8 KB of RAM).
// Wiring: DIN=MOSI, CLK=SCK, CS=10, DC=9, RST=8, BUSY=7
// Each refresh blocks for several seconds.
#if defined(__AVR__)
#define EPD_HEIGHT 96
#else
#define EPD_HEIGHT 296
#endif

#include <stdarg.h>
#include <stdio.h>
#include <SPI.h>
#include <Periph.h>

static void PRINT(const char* fmt, ...) {
    char buf[96];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    Serial.print(buf);
}
#define NOW_MS() ((uint32_t)millis())

typedef IL3820Full<DisplayConnection> Epd;

OutputPinArduino cs(10);                            // Create CS# pin, (pin)
OutputPinArduino dc(9);                             // Create D/C# pin, (pin)
OutputPinArduino res(8);                            // Create RES# pin, (pin)
InputPinArduino  busy(7);                           // Create BUSY pin, (pin)
DisplayConnection connection(SPI, &cs, &dc, &res, &busy,
                             SPISettings(4000000, MSBFIRST, SPI_MODE0),
                             DisplayWireMode::kSimplex, 10000);  // Create display connection, (spi, cs, dc, res, busy, settings, wireMode, resetPulseUs=200 µs)

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();

    // constructed here, after SPI.begin(): the constructor talks to the controller
    static Epd epd(connection, 128, EPD_HEIGHT);      // Create IL3820 driver, (connection, width=240, height=320, busy_timeout_ms=30000 ms)
    if (!epd.valid()) {
        Serial.println("IL3820 init failed: check wiring and RAM");
        return;
    }

    // --- Compose the status card in the framebuffer ---
    // White page with a one-pixel black border and a black header bar across the top 30 rows.
    epd.clear(Epd::WHITE);                                                     // Fill framebuffer, (color=WHITE)
    epd.draw_rect(0, 0, epd.width(), epd.height(), Epd::BLACK);                // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    epd.draw_rect(0, 0, epd.width(), 30, Epd::BLACK, true);                    // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)

    // --- Bar chart of six values ---
    // Axes first, then one filled bar per value, scaled to the panel height.
    static const int16_t values[6] = {60, 110, 80, 170, 140, 95};
    const int16_t base = static_cast<int16_t>(epd.height() - 24);
    const int16_t span = static_cast<int16_t>(base - 50);
    epd.draw_line(12, base, 124, base, Epd::BLACK);                            // Draw line, (x0, y0, x1, y1, color=BLACK)
    epd.draw_line(12, 50, 12, base, Epd::BLACK);                               // Draw line, (x0, y0, x1, y1, color=BLACK)
    for (int i = 0; i < 6; i++) {
        int16_t v = static_cast<int16_t>(static_cast<int32_t>(values[i]) * span / 190);
        epd.draw_rect(18 + i * 18, base - v, 10, v, Epd::BLACK, true);         // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    }

    // --- First full update ---
    // show() writes the RAM and blocks until BUSY goes low again.
    uint32_t t0 = NOW_MS();
    bool ok = epd.show();                                                      // Update display, () → bool
    PRINT("show %s after %lu ms\n", ok ? "done" : "timed out", (unsigned long)(NOW_MS() - t0));

    // --- Change one bar and rewrite only its columns ---
    // show_region() sends only that window to RAM; the waveform is still a full one,
    // so the whole panel flashes.
    epd.draw_rect(54, 50, 10, span, Epd::WHITE, true);                         // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    epd.draw_rect(54, base - span / 5, 10, span / 5, Epd::BLACK, true);        // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    t0 = NOW_MS();
    ok = epd.show_region(54, 50, 10, span);                                    // Write a RAM window and update, (x, y, w, h) → bool
    PRINT("show_region %s after %lu ms\n", ok ? "done" : "timed out", (unsigned long)(NOW_MS() - t0));
    t0 = NOW_MS();
    epd.wait_busy();                                                           // Wait for BUSY low, () → bool
    PRINT("BUSY wait took %lu ms\n", (unsigned long)(NOW_MS() - t0));

    // --- Keep the image, power down ---
    // The picture stays without power; deep sleep stops the controller drawing current.
    epd.sleep();                                                               // Enter deep sleep, () → bool
}

void loop() {}
