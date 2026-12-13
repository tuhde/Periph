// ST7735 complete example: 1.8" 128 x 160 TFT module, Raspberry Pi (Linux GCC)
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
// Every Full method of the driver.
#include <cstdio>
#include <cstdlib>
#include "DisplayConnectionLinux.h"
#include "OutputPinLinux.h"
#include "InputPinLinux.h"
#include "ST7735.h"

#include <time.h>
#include <unistd.h>
#define PRINT std::printf
#define DELAY_MS(ms) usleep((ms) * 1000u)

static inline uint32_t NOW_MS() {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return static_cast<uint32_t>(t.tv_sec * 1000u + t.tv_nsec / 1000000u);
}

static void run(ST7735Full<DisplayConnectionLinux>& tft) {
    static uint16_t sprite[256];
    static uint16_t row[100];
    static const uint8_t positive[16] = {0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D, 0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10};
    static const uint8_t negative[16] = {0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D, 0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10};

    PRINT("%u x %u\n", tft.width(), tft.height());          // Logical size, () → uint16_t
    tft.fill(tft.BLACK);                                    // Fill screen, (color) → void
    tft.fill_rect(10, 10, 50, 30, tft.RED);                 // Fill rectangle, (x, y, w, h, color) → void
                                                            // clipped to the screen; fully off screen sends nothing
    tft.draw_pixel(5, 5, tft.WHITE);                        // Set one pixel, (x, y, color) → void
    tft.draw_hline(0, 45, 128, tft.YELLOW);                 // Horizontal line, (x, y, length, color) → void
    tft.draw_vline(64, 0, 160, tft.CYAN);                   // Vertical line, (x, y, length, color) → void
    tft.draw_line(0, 0, 127, 159, tft.GREEN);               // Line, (x0, y0, x1, y1, color) → void
                                                            // Bresenham, straight runs are sent as one window
    tft.draw_rect(40, 55, 48, 36, tft.MAGENTA);             // Rectangle, (x, y, w, h, color, fill=false) → void
    tft.draw_rect(48, 62, 32, 22, tft.color565(255, 128, 0), true);  // Filled rectangle, (x, y, w, h, color, fill=false) → void
                                                            // color565 packs (r, g, b) → uint16_t RGB565
    for (uint16_t i = 0; i < 256; i++) sprite[i] = ((i / 16 + i % 16) & 1) ? tft.WHITE : tft.BLUE;
    tft.blit(10, 100, 16, 16, sprite, 256);                 // Copy bitmap, (x, y, w, h, data, len) → bool
                                                            // big-endian bytes or 16-bit values

    for (uint16_t x = 0; x < 100; x++) row[x] = tft.color565(x * 2, x * 2, x * 2);
    tft.begin_pixels(14, 130, 100, 16);                     // Open memory write, (x, y, w, h) → bool
                                                            // window must lie inside the screen
    for (uint8_t i = 0; i < 16; i++) tft.write_pixels(row, 100);  // Append pixels, (data, len) → void
    tft.end_pixels();                                       // Close memory write, () → void
    DELAY_MS(2000);

    tft.set_rotation(1);                                    // Orientation, (rotation 0..3) → void
                                                            // MADCTL; the screen is not redrawn
    tft.fill_rect(0, 0, 40, 20, tft.RED);                   // Fill rectangle, (x, y, w, h, color) → void
    tft.set_rotation(0);                                    // Orientation, (rotation 0..3) → void
    tft.set_color_order(false);                             // Colour order, (bgr) → void
    DELAY_MS(1000);
    tft.set_color_order(true);                              // Colour order, (bgr) → void
    tft.set_inversion(true);                                // Inversion, (on) → void
    DELAY_MS(1000);
    tft.set_inversion(false);                               // Inversion, (on) → void

    tft.set_scroll_area(20, 20);                            // Scroll areas, (top=0, bottom=0) → void
                                                            // fixed rows at top and bottom; rotation 0 only
    for (int offset = 0; offset <= 120; offset += 2) {
        tft.scroll(offset);                                 // Scroll, (offset) → void
        DELAY_MS(10);
    }
    tft.scroll_off();                                       // Leave scroll mode, () → void

    tft.set_partial_area(40, 119);                          // Partial area, (first_row, last_row) → void
    DELAY_MS(1000);
    tft.partial_off();                                      // Normal mode, () → void
    tft.set_idle(true);                                     // Idle mode (8 colours), (on) → void
    DELAY_MS(1000);
    tft.set_idle(false);                                    // Idle mode (8 colours), (on) → void
    tft.set_tearing(true, false);                           // TE output, (on, hblank=false) → void
    tft.set_tearing(false);                                 // TE output, (on, hblank=false) → void
    tft.set_gamma_curve(2);                                 // Gamma curve, (curve 1..4) → void
    tft.set_gamma_curve(1);                                 // Gamma curve, (curve 1..4) → void

    tft.set_frame_rate(1, 44, 45);                          // Frame rate, (rtna 0..15, front=44, back=45) → void
                                                            // 1 = about 80 Hz at 160 lines
    tft.set_inversion_control(true, true, true);            // Inversion type, (normal, idle, partial) → void
                                                            // true = column inversion, false = dot inversion
    tft.set_power_control(5, 2, 2);                         // Analog supply, (avdd 0..7, vrhp 0..31, vrhn 0..31) → void
    tft.set_gate_voltage(3, 1, 1);                          // Gate voltages, (vgh25 0..3, vgl 0..3, vgh 0..2) → void
    tft.set_vcom(14);                                       // VCOM, (code 0..63) → void
    tft.set_gamma_table(positive, negative);                // Gamma tables, (positive 16 B, negative 16 B) → void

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

int main() {
    const char* chip_path = getenv("GPIO_CHIP");
    if (!chip_path) chip_path = "/dev/gpiochip0";

    OutputPinLinux dc(chip_path, 25);                   // Create D/C# pin, (chip_path, offset=25)
    OutputPinLinux res(chip_path, 17, true);            // Create RES# pin, (chip_path, offset=17, initial_high=false)
    OutputPinLinux bl(chip_path, 24);                   // Create backlight pin, (chip_path, offset=24)
    DisplayConnectionLinux connection(0, 0, &dc, &res, nullptr, DisplayWireMode::kSimplex, 15000000);  // Create display connection, (bus=0, device=0, dc, res, busy, wireMode=kSimplex, max_speed_hz=15000000)
    connection.setBacklightPin(&bl);                    // Attach backlight, (bl)
    ST7735Full<DisplayConnectionLinux> tft(connection);  // Create ST7735 driver, (connection, panel=kGreen128x160, rotation=0, width=0, height=0, x_offset=-1, y_offset=-1, invert=-1, bgr=-1)
    if (!tft.valid()) {
        PRINT("ST7735 init failed (check wiring)\n");
        return 1;
    }
    run(tft);
    return 0;
}
