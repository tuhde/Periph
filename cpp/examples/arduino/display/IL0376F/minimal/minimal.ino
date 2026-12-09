// IL0376F minimal example: 200 x 300 B/W e-paper panel, Arduino (full 200 x 300 frame on boards with >= 32 KB RAM; AVR boards run a 64 x 64 window).
// Wiring: DIN=MOSI, CLK=SCK, CS=10, DC=9, RST=8, BUSY=7
// Each refresh blocks for tens of seconds.
// AVR boards have 8 KB of RAM: run a 64 x 64 window there (TRES), the full 200 x 300 elsewhere.
#if defined(__AVR__)
#define EPD_WIDTH  64
#define EPD_HEIGHT 64
#else
#define EPD_WIDTH  200
#define EPD_HEIGHT 300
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

// The chip has no OTP waveform: kWaveform must be the module vendor's eight 15-byte LUTs (0x20..0x27).
// This all-zero placeholder drives nothing; replace it before expecting a picture.
static const uint8_t kWaveform[120] = {0};
static uint8_t bwBuffer[((EPD_WIDTH + 3) / 4) * EPD_HEIGHT];

OutputPinArduino cs(10);                            // Create CS# pin, (pin)
OutputPinArduino dc(9);                             // Create D/C# pin, (pin)
OutputPinArduino res(8);                            // Create RES# pin, (pin)
InputPinArduino  busy(7);                           // Create BUSY_N pin, (pin)
DisplayConnection connection(SPI, &cs, &dc, &res, &busy);  // Create display connection, (spi, cs, dc, res, busy, settings, wireMode=kSimplex)
IL0376FMinimal<DisplayConnection> epd(connection, kWaveform, bwBuffer, nullptr, EPD_WIDTH, EPD_HEIGHT);  // Create IL0376F driver, (connection, waveform, bw, red=nullptr, width, height, busy_timeout_ms=30000)

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();
    if (!epd.valid()) {
        PRINT("IL0376F init failed: BUSY_N never went high\n");
        return;
    }
    typedef IL0376FMinimal<DisplayConnection> Epd;
    epd.clear(Epd::WHITE);                                                             // Fill framebuffer, (color=WHITE)
    epd.set_pixel(10, 10, Epd::BLACK);                                                 // Set pixel, (x, y, color=BLACK)
    for (int16_t x = 20; x < 120; x++) {
        epd.set_pixel(x, 40, Epd::BLACK);                                                // Set pixel, (x, y, color=BLACK)
    }
    epd.show();                                                                        // Update display (tens of seconds), () → bool
    epd.sleep();                                                                       // Power off, () → bool
}

void loop() {}
