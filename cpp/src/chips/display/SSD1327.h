#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/Connection.h"
#include "MonoOledBase.h"

/** @brief SSD1327 128 x 128 16-gray OLED controller-driver — minimal interface (I²C).
 *
 *  Drives a 4-bit-per-pixel grayscale SSD1327 OLED panel (typically a 1.5" 128 x 128 module) over
 *  I²C at 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). The chip is write-only and needs an external
 *  panel supply (VCC, 8-18 V) on the module.
 *
 *  All drawing goes into a framebuffer of `width / 2 * height` bytes (8192 at 128 x 128) that lives
 *  inside the object. One byte holds two horizontally adjacent pixels; the LOW nibble is the left
 *  pixel. show() sends the whole framebuffer through a 64-column x 128-row window.
 *
 *  No heap allocation, no exceptions; invalid arguments are reported through valid().
 *
 *  @param connection Connection at 0x3C or 0x3D.
 *  @param width      Visible columns, even, 2..128 (default 128).
 *  @param height     Rows, 16..128 (default 128).
 *  @param remap      Value for the 0xA0 re-map command (default 0x00, the chip's reset value).
 */
class SSD1327Minimal {
public:
    static constexpr uint16_t WIDTH  = 128;
    static constexpr uint16_t HEIGHT = 128;
    static constexpr uint8_t  GRAY_MAX = 15;
    /** @brief Largest write in bytes including the control byte. */
    static constexpr size_t I2C_CHUNK = MonoOledI2CBus::CHUNK;

    static constexpr uint8_t CMD_COLUMN      = 0x15;
    static constexpr uint8_t CMD_ROW         = 0x75;
    static constexpr uint8_t CMD_CONTRAST    = 0x81;
    static constexpr uint8_t CMD_REMAP       = 0xA0;
    static constexpr uint8_t CMD_START_LINE  = 0xA1;
    static constexpr uint8_t CMD_OFFSET      = 0xA2;
    static constexpr uint8_t CMD_MODE_NORMAL = 0xA4;
    static constexpr uint8_t CMD_MULTIPLEX   = 0xA8;
    static constexpr uint8_t CMD_FUNCTION_A  = 0xAB;
    static constexpr uint8_t CMD_DISPLAY_OFF = 0xAE;
    static constexpr uint8_t CMD_DISPLAY_ON  = 0xAF;
    static constexpr uint8_t CMD_PHASE       = 0xB1;
    static constexpr uint8_t CMD_CLOCK       = 0xB3;
    static constexpr uint8_t CMD_GPIO        = 0xB5;
    static constexpr uint8_t CMD_PRECHARGE2  = 0xB6;
    static constexpr uint8_t CMD_GRAY_TABLE  = 0xB8;
    static constexpr uint8_t CMD_GRAY_LINEAR = 0xB9;
    static constexpr uint8_t CMD_PRECHARGE_V = 0xBC;
    static constexpr uint8_t CMD_VCOMH       = 0xBE;
    static constexpr uint8_t CMD_FUNCTION_B  = 0xD5;
    static constexpr uint8_t CMD_LOCK        = 0xFD;

    /** @brief Construct the driver and run the initialization sequence (about 500 ms). */
    SSD1327Minimal(Connection& connection, uint16_t width = 128, uint16_t height = 128,
                   uint8_t remap = 0x00)
        : SSD1327Minimal(nullptr, &connection, width, height, remap) {}

    /** @brief True when the arguments were valid. */
    bool valid() const { return _valid; }
    /** @brief Visible columns. */
    uint16_t width() const { return _width; }
    /** @brief Rows. */
    uint16_t height() const { return _height; }

    /** @brief Fill the framebuffer with one gray level (0..15). Call show() to update the panel. */
    void clear(uint8_t gray = 0);
    /** @brief Set one pixel to a gray level 0..15. Out-of-range coordinates are ignored. */
    void set_pixel(int16_t x, int16_t y, uint8_t gray = 15);
    /** @brief Write the whole framebuffer to the display RAM. */
    void show();

protected:
    SSD1327Minimal(MonoOledBus* bus, Connection* connection, uint16_t width, uint16_t height,
                   uint8_t remap);
    /** @brief Constructor for the SPI classes: the transport is already built. */
    SSD1327Minimal(MonoOledBus& bus, uint16_t width, uint16_t height, uint8_t remap)
        : SSD1327Minimal(&bus, nullptr, width, height, remap) {}

    void _command(const uint8_t* bytes, size_t len);
    void _command1(uint8_t a);
    void _command2(uint8_t a, uint8_t b);
    void _window(uint8_t col0, uint8_t col1, uint8_t row0, uint8_t row1);

    MonoOledI2CBus _i2c;
    MonoOledBus&   _bus;
    bool           _valid;
    uint16_t       _width;
    uint16_t       _height;
    uint16_t       _row_bytes;
    uint8_t        _remap;
    bool           _deep;
    bool           _second_precharge;
    bool           _ext_vsl;
    uint8_t        _fb[(WIDTH / 2) * HEIGHT];

private:
    void _init_sequence();
};

/** @brief SSD1327 OLED controller-driver — full interface (I²C).
 *
 *  Extends SSD1327Minimal with drawing primitives, contrast, sleep, invert, all-on tests, flip and
 *  remap, start line, offset, multiplex, clock, phase lengths, second pre-charge, pre-charge voltage,
 *  VCOMH, gray table, VDD regulator, external VSL, GPIO, command lock, horizontal scroll and raw commands.
 *  Setters return false when an argument is out of range (nothing is sent).
 */
class SSD1327Full : public SSD1327Minimal {
public:
    SSD1327Full(Connection& connection, uint16_t width = 128, uint16_t height = 128, uint8_t remap = 0x00)
        : SSD1327Minimal(nullptr, &connection, width, height, remap) {}

    /** @brief Return a framebuffer pixel (0..15); out-of-range coordinates read as 0. */
    uint8_t get_pixel(int16_t x, int16_t y) const;
    /** @brief Fill the framebuffer with one gray level. */
    void fill(uint8_t gray = 15) { clear(gray); }
    /** @brief Draw a Bresenham line. */
    void draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1, uint8_t gray = 15);
    /** @brief Draw a rectangle outline or filled rectangle. */
    void draw_rect(int16_t x, int16_t y, int16_t w, int16_t h, uint8_t gray = 15, bool fill = false);
    /** @brief Copy a 1-bpp bitmap (row-major, MSB first, rows padded to bytes), set bits drawn in @p gray. */
    bool blit(int16_t x, int16_t y, const uint8_t* data, size_t len, int16_t w, int16_t h, uint8_t gray = 15);
    /** @brief Copy a 4-bpp bitmap (row-major, low nibble = left pixel, rows padded to bytes). */
    bool blit_gray(int16_t x, int16_t y, const uint8_t* data, size_t len, int16_t w, int16_t h);
    /** @brief Send only a window of the framebuffer (x is widened to even boundaries). */
    void show_region(int16_t x, int16_t y, int16_t w, int16_t h);

    /** @brief Contrast, 0..255 (reset 0x7F). */
    void set_contrast(uint8_t value);
    /** @brief Display on or off (RAM and settings kept). */
    void set_display(bool on);
    /** @brief Display off; with @p deep the internal VDD regulator is switched off too. */
    void sleep(bool deep = true);
    /** @brief Leave sleep (re-enables the regulator after a deep sleep), display on, 200 ms wait. */
    void wake();
    /** @brief Inverse display. */
    void set_invert(bool on);
    /** @brief Test mode 0 normal, 1 all pixels GS15, 2 all pixels GS0. */
    bool set_all_on(uint8_t mode);
    /** @brief Mirror columns (remap 0x03) and/or rows (0x10); the framebuffer is unchanged. */
    void set_flip(bool horizontal, bool vertical);
    /** @brief Raw re-map byte. */
    void set_remap(uint8_t value);
    /** @brief RAM line shown at COM0, 0..127. */
    void set_start_line(uint8_t line);
    /** @brief COM offset, 0..127. */
    void set_display_offset(uint8_t offset);
    /** @brief Multiplex ratio 16..128. */
    bool set_multiplex(uint8_t ratio);
    /** @brief Clock divide 1..16, oscillator 0..15. */
    bool set_clock(uint8_t divide, uint8_t osc);
    /** @brief Phase lengths 1..15 each. */
    bool set_phase_length(uint8_t phase1, uint8_t phase2);
    /** @brief Second pre-charge enable and period 1..15. */
    bool set_second_precharge(bool enable, uint8_t period);
    /** @brief Pre-charge voltage 0..8. */
    bool set_precharge_voltage(uint8_t value);
    /** @brief VCOMH level 0..7. */
    bool set_vcomh(uint8_t value);
    /** @brief Load a gray table: 15 strictly increasing widths 1..63, or nullptr for the linear table. */
    bool set_gray_table(const uint8_t* widths);
    /** @brief Internal (true) or external VDD regulator. */
    void set_vdd_regulator(bool internal);
    /** @brief External (true) or internal VSL. */
    void set_external_vsl(bool external);
    /** @brief GPIO pin mode 0..3. */
    bool set_gpio(uint8_t mode);
    /** @brief Lock or unlock the command interface. */
    void set_command_lock(bool lock);
    /** @brief Configure a horizontal scroll (interval 0..7); start it with scroll_start(). */
    bool set_scroll_horizontal(bool right, uint8_t start_row, uint8_t end_row, uint8_t interval,
                               uint8_t start_col = 0, uint8_t end_col = 63);
    /** @brief Start scrolling. */
    void scroll_start();
    /** @brief Stop scrolling and rewrite the RAM from the framebuffer. */
    void scroll_stop();
    /** @brief Send raw bytes as one command stream. */
    void send_command(const uint8_t* bytes, size_t len);

protected:
    SSD1327Full(MonoOledBus& bus, uint16_t width, uint16_t height, uint8_t remap)
        : SSD1327Minimal(bus, width, height, remap) {}

private:
    void _function_b();
};

namespace ssd1327_detail {
/** Base-from-member: the transport must exist before the driver base class runs its initialisation. */
template <typename CONN>
struct SpiBusHolder {
    explicit SpiBusHolder(CONN& connection) : spi_bus(connection) {}
    MonoOledSpiBus<CONN, SSD1327Minimal::WIDTH> spi_bus;
};
}  // namespace ssd1327_detail

/** @brief SSD1327 over 4-wire SPI — minimal interface (display connection: CS, D/C, RES; no BUSY). */
template <typename CONN>
class SSD1327SpiMinimal : private ssd1327_detail::SpiBusHolder<CONN>, public SSD1327Minimal {
public:
    explicit SSD1327SpiMinimal(CONN& connection, uint16_t width = 128, uint16_t height = 128,
                               uint8_t remap = 0x00)
        : ssd1327_detail::SpiBusHolder<CONN>(connection),
          SSD1327Minimal(this->spi_bus, width, height, remap) {}
};

/** @brief SSD1327 over 4-wire SPI — full interface. */
template <typename CONN>
class SSD1327SpiFull : private ssd1327_detail::SpiBusHolder<CONN>, public SSD1327Full {
public:
    explicit SSD1327SpiFull(CONN& connection, uint16_t width = 128, uint16_t height = 128,
                            uint8_t remap = 0x00)
        : ssd1327_detail::SpiBusHolder<CONN>(connection),
          SSD1327Full(this->spi_bus, width, height, remap) {}
};
