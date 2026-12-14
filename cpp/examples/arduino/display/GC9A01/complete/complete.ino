// GC9A01 complete example: round 240 x 240 TFT module, Arduino (no framebuffer: also runs on AVR)
// Wiring: SDA=MOSI, SCL=SCK, CS=10, DC=9, RES=8, BL=7 (no BUSY line).
// Every Full method of the driver.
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
#define DELAY_MS(ms) delay(ms)
#define NOW_MS() ((uint32_t)millis())

OutputPinArduino cs(10);                            // Create CS# pin, (pin)
OutputPinArduino dc(9);                             // Create D/C# pin, (pin)
OutputPinArduino res(8);                            // Create RES# pin, (pin)
OutputPinArduino bl(7);                             // Create backlight pin, (pin)
DisplayConnection connection(SPI, &cs, &dc, &res, nullptr, SPISettings(10000000, MSBFIRST, SPI_MODE0));  // Create display connection, (spi, cs, dc, res, busy, settings, wireMode=kSimplex)

static void run(GC9A01Full<DisplayConnection>& tft) {
    static uint16_t sprite[256];
    static uint16_t row[120];
    static const uint8_t positive[12] = {0x45, 0x09, 0x08, 0x08, 0x26, 0x2A, 0x43, 0x70, 0x72, 0x36, 0x37, 0x6F};
    static const uint8_t negative[12] = {0x45, 0x09, 0x08, 0x08, 0x26, 0x2A, 0x43, 0x70, 0x72, 0x36, 0x37, 0x6F};

    PRINT("%u x %u\n", tft.width(), tft.height());          // Logical size, () → uint16_t
    tft.fill(tft.BLACK);                                    // Fill screen, (color) → void
    tft.fill_rect(60, 40, 60, 40, tft.RED);                 // Fill rectangle, (x, y, w, h, color) → void
                                                            // clipped to the screen; fully off screen sends nothing
    tft.draw_pixel(120, 30, tft.WHITE);                     // Set one pixel, (x, y, color) → void
    tft.draw_hline(20, 90, 200, tft.YELLOW);                 // Horizontal line, (x, y, length, color) → void
    tft.draw_vline(120, 20, 200, tft.CYAN);                 // Vertical line, (x, y, length, color) → void
    tft.draw_line(40, 40, 199, 199, tft.GREEN);             // Line, (x0, y0, x1, y1, color) → void
                                                            // Bresenham, straight runs are sent as one window
    tft.draw_rect(80, 80, 80, 60, tft.MAGENTA);             // Rectangle, (x, y, w, h, color, fill=false) → void
    tft.draw_rect(90, 90, 60, 40, tft.color565(255, 128, 0), true);  // Filled rectangle, (x, y, w, h, color, fill=false) → void
                                                            // color565 packs (r, g, b) → uint16_t RGB565
    for (uint16_t i = 0; i < 256; i++) sprite[i] = ((i / 16 + i % 16) & 1) ? tft.WHITE : tft.BLUE;
    tft.blit(60, 170, 16, 16, sprite, 256);                 // Copy bitmap, (x, y, w, h, data, len) → bool
                                                            // big-endian bytes or 16-bit values

    for (uint16_t x = 0; x < 120; x++) row[x] = tft.color565(x * 2, x * 2, x * 2);
    tft.begin_pixels(60, 190, 120, 16);                     // Open memory write, (x, y, w, h) → bool
                                                            // window must lie inside the screen
    for (uint8_t i = 0; i < 16; i++) tft.write_pixels(row, 120);  // Append pixels, (data, len) → void
    tft.end_pixels();                                       // Close memory write, () → void
    DELAY_MS(2000);

    tft.set_rotation(1);                                    // Orientation, (rotation 0..3) → void
                                                            // MADCTL; the screen is not redrawn
    tft.fill_rect(0, 0, 40, 20, tft.RED);                   // Fill rectangle, (x, y, w, h, color) → void
    tft.set_rotation(0);                                    // Orientation, (rotation 0..3) → void
    tft.set_color_order(false);                             // Colour order, (bgr) → void
    DELAY_MS(1000);
    tft.set_color_order(true);                              // Colour order, (bgr) → void
    tft.set_inversion(false);                                // Inversion, (on) → void
    DELAY_MS(1000);
    tft.set_inversion(true);                                // Inversion, (on) → void

    tft.set_scroll_area(20, 20);                            // Scroll areas, (top=0, bottom=0) → void
                                                            // fixed rows at top and bottom; rotation 0 only
    for (int offset = 0; offset <= 200; offset += 4) {
        tft.scroll(offset);                                 // Scroll, (offset) → void
        DELAY_MS(10);
    }
    tft.scroll_off();                                       // Leave scroll mode, () → void

    tft.set_partial_area(60, 179);                          // Partial area, (first_row, last_row) → void
    DELAY_MS(1000);
    tft.partial_off();                                      // Normal mode, () → void
    tft.set_idle(true);                                     // Idle mode (8 colours), (on) → void
    DELAY_MS(1000);
    tft.set_idle(false);                                    // Idle mode (8 colours), (on) → void
    tft.set_tearing(true, false);                           // TE output, (on, hblank=false) → void
    tft.set_tearing(false);                                 // TE output, (on, hblank=false) → void
    tft.set_gamma_curve(1);                                 // Gamma curve, (curve) → void
                                                            // not supported: the GC9A01 has no gamma curves

    tft.set_brightness(128);                                // Display brightness, (value 0..255) → void
                                                            // only visible if the backlight is driven from LEDPWM
    tft.set_dot_inversion(2);                               // Drive inversion, (dots 0, 1, 2, 4, 8) → void
    tft.set_dot_inversion(4);                               // Drive inversion, (dots 0, 1, 2, 4, 8) → void
    tft.set_power_control(19, 19, 34);                      // Grayscale voltages, (vreg1a 0..127, vreg1b 0..127, vrh 0..63) → void
    tft.set_gamma_table(positive, negative);                // Gamma tables, (positive 12 B, negative 12 B) → void

    uint8_t id[3];
    if (tft.read_id(id)) {                                  // Read ID bytes, (id[3]) → bool
        PRINT("ID %02X %02X %02X\n", id[0], id[1], id[2]);  // needs a half-duplex wire mode
    } else {
        PRINT("read_id needs a half-duplex wire mode\n");
    }

    tft.display_off();                                      // Blank display, () → void
    tft.display_on();                                       // Show display, () → void
    tft.set_backlight(false);                               // Backlight, (on) → void
    tft.set_backlight(true);                                // Backlight, (on) → void
    tft.send_command(0x13);                                 // Raw command, (cmd, params=nullptr, len=0) → void
    tft.sleep();                                            // Sleep, () → void
    DELAY_MS(1000);
    tft.wake();                                             // Wake, () → void
    PRINT("done\n");
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();
    connection.setBacklightPin(&bl);                // Attach backlight, (bl)
    static GC9A01Full<DisplayConnection> tft(connection);  // Create GC9A01 driver, (connection, rotation=0, mirror_x=true, invert=true, bgr=true)
    if (!tft.valid()) {
        PRINT("GC9A01 init failed (check wiring)\n");
        return;
    }
    run(tft);
}

void loop() {}
