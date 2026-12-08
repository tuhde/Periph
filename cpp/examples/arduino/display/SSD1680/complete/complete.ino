// SSD1680 complete example: Waveshare 2.7inch e-Paper (B) V2 (176 x 264), Arduino (AVR boards run a 176 x 96 window to fit their 8 KB of RAM).
// Wiring: DIN=MOSI, CLK=SCK, CS=10, DC=9, RST=8, BUSY=7
// Each refresh blocks for several seconds (about 15 s on three-colour panels).
#if defined(__AVR__)
#define EPD_HEIGHT 96
#else
#define EPD_HEIGHT 264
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

typedef SSD1680Full<DisplayConnection> Epd;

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
    static Epd epd(connection, 176, EPD_HEIGHT);      // Create SSD1680 driver, (connection, width=176, height=296, busy_timeout_ms=30000 ms)
    if (!epd.valid()) {
        Serial.println("SSD1680 init failed: check wiring and RAM");
        return;
    }

    epd.clear(Epd::WHITE);                                                     // Fill framebuffer, (color=WHITE)
                                                                               // B/W plane white, red plane empty
    epd.set_pixel(5, 5, Epd::BLACK);                                           // Set pixel, (x, y, color=BLACK) → bool
                                                                               // clears the B/W bit for that pixel
    epd.draw_rect(20, 20, 100, 60, Epd::RED, true);                            // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                               // filled red block, allocates the red plane
    epd.draw_line(0, 0, 175, 263, Epd::BLACK);                                 // Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                               // Bresenham diagonal
    static const uint8_t box[4] = {0xFF, 0x81, 0x81, 0xFF};
    epd.blit(130, 20, box, 8, 4);                                              // Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                               // 8 x 4 box, MSB first
    uint8_t colour = epd.get_pixel(30, 30);                                    // Read framebuffer pixel, (x, y) → colour
                                                                               // RED here
    epd.set_flip(false, false);                                                // Mirror output, (horizontal, vertical)
                                                                               // data entry X+/Y+, the default orientation
    epd.set_update_mode(Epd::MODE_COLOR);                                      // Select update mode, (mode)
                                                                               // three-colour waveform, sequence 0xF7
    epd.show();                                                                // Update display, () → bool
                                                                               // writes both planes, updates, waits for BUSY
    epd.draw_rect(40, 40, 80, 40, Epd::BLACK, true);                           // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                               // changes the framebuffer only
    epd.show_region(40, 40, 80, 40);                                           // Write a RAM window and update, (x, y, w, h) → bool
                                                                               // less SPI traffic, same refresh time
    epd.refresh();                                                             // Update from RAM, () → bool
                                                                               // re-runs the update without writing RAM
    bool ready = epd.wait_busy(1000);                                          // Wait for BUSY low, (timeout_ms) → bool
                                                                               // false when BUSY stays high

    // The settings below are not followed by a refresh: voltages and waveforms are
    // panel specific, and wake() restores the initialisation values.
    epd.set_gate_scan(false, false, false);                                    // Set gate scan order, (gd, sm, tb)
                                                                               // driver output control B[2:0] = 0
    epd.set_gate_voltage(20.0f);                                               // Set VGH, (volts 10–20 V)
                                                                               // 0.5 V steps
    epd.set_source_voltage(15.0f, 5.0f, -15.0f);                               // Set source voltages, (vsh1 V, vsh2 V, vsl V) → bool
                                                                               // the power-on values
    epd.set_vcom(-2.0f);                                                       // Set VCOM, (volts -0.2 – -3.0 V)
                                                                               // 0.1 V steps
    epd.set_border(0x05);                                                      // Set border waveform, (value)
                                                                               // border follows the white LUT
    epd.set_soft_start(0x8B, 0x9C, 0x96, 0x0F);                                // Set booster soft start, (a, b, c, d)
                                                                               // the power-on values
    epd.set_temperature_sensor(true);                                          // Select temperature sensor, (internal)
                                                                               // on-chip sensor
    epd.write_temperature(25.0f);                                              // Write temperature register, (celsius °C)
                                                                               // 12-bit value, 1/16 °C per LSB
    epd.set_source_output_mode(false);                                         // Select source range, (narrow)
                                                                               // S0 to S175
    static const uint8_t lut[153] = {0};
    epd.write_lut(lut, sizeof(lut));                                           // Load a user waveform, (lut, len 153 or 159) → bool
                                                                               // placeholder: use the panel maker's table
    epd.send_command(0x7F);                                                    // Send raw command, (command, data=nullptr, len=0)
                                                                               // NOP
    epd.sleep(false);                                                          // Enter deep sleep, (retain_ram=true) → bool
                                                                               // mode 2: RAM content is lost
    epd.wake();                                                                // Reset and re-initialise, () → bool
                                                                               // framebuffer kept, OTP waveform restored
    epd.sleep();                                                               // Enter deep sleep, (retain_ram=true) → bool
                                                                               // leave the controller powered down
    PRINT("colour %u, ready %d\n", colour, ready ? 1 : 0);
    PRINT("===DONE: 0 passed, 0 failed===\n");
}

void loop() {}
