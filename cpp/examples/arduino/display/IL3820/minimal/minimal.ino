// IL3820 minimal example: IL3820 e-paper panel (128 x 296, believed), Arduino (AVR boards run a 128 x 96 window to fit their 8 KB of RAM).
// Wiring: DIN=MOSI, CLK=SCK, CS=10, DC=9, RST=8, BUSY=7
// Each refresh blocks for several seconds.
#if defined(__AVR__)
#define EPD_HEIGHT 96
#else
#define EPD_HEIGHT 296
#endif

#include <SPI.h>
#include <Periph.h>

typedef IL3820Minimal<DisplayConnection> Epd;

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

    epd.clear(Epd::WHITE);                                                     // Fill framebuffer, (color=WHITE)
    epd.set_pixel(10, 10, Epd::BLACK);                                         // Set pixel, (x, y, color=BLACK) → bool
    for (int16_t x = 20; x < 120; x++) {
        epd.set_pixel(x, 40, Epd::BLACK);                                      // Set pixel, (x, y, color=BLACK) → bool
    }
    epd.show();                                                                // Update display (blocks for several seconds), () → bool
    epd.sleep();                                                               // Enter deep sleep, () → bool
}

void loop() {}
