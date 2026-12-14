#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/Connection.h"
#include "MonoOledBase.h"

/** @brief Chip of the ST7565 command set family; selects the few points where they differ. */
enum class ST756xVariant : uint8_t { ST7565, ST7567, UC1701, NT7534 };

/** @brief Common base of the ST7565 command set family (ST7565 / ST7567 here, UC1701 / NT7534 in
 *  UC1701.h): commands, settings cache and column mapping.
 *
 *  Not used directly; see ST7565Minimal (SPI), ST7567Minimal (I²C), ST7567SpiMinimal (SPI) and
 *  UC1701Minimal / NT7534Minimal (SPI).
 *
 *  All drawing goes into a framebuffer of `width * height / 8` bytes (page-major, bit 0 = top
 *  pixel of the page; 1056 bytes at the maximum size) that lives inside the object; show() sends it
 *  page by page. The LCD drive voltage is set by the regulation ratio (coarse) and the contrast
 *  (fine): V0 = ratio * (99 + contrast) / 162 * 2.1 V.
 *
 *  No heap allocation, no exceptions; invalid arguments are reported through valid().
 */
class ST756xCore {
public:
    static constexpr uint16_t WIDTH  = 132;
    static constexpr uint16_t HEIGHT = 64;
    /** @brief RAM page of the icon line. */
    static constexpr uint8_t ICON_PAGE = 8;

    static constexpr uint8_t CMD_COL_LO     = 0x00;   // | column[3:0]
    static constexpr uint8_t CMD_COL_HI     = 0x10;   // | column[7:4]
    static constexpr uint8_t CMD_RATIO      = 0x20;   // | RR
    static constexpr uint8_t CMD_POWER      = 0x28;   // | booster << 2 | regulator << 1 | follower
    static constexpr uint8_t CMD_START_LINE = 0x40;   // | line
    static constexpr uint8_t CMD_VOLUME     = 0x81;   // + EV
    static constexpr uint8_t CMD_SEG        = 0xA0;   // | reversed
    static constexpr uint8_t CMD_BIAS       = 0xA2;   // | (1 for 1/7)
    static constexpr uint8_t CMD_ALL_ON     = 0xA4;   // | on
    static constexpr uint8_t CMD_INVERT     = 0xA6;   // | on
    static constexpr uint8_t CMD_DISPLAY    = 0xAE;   // | on
    static constexpr uint8_t CMD_PAGE       = 0xB0;   // | page
    static constexpr uint8_t CMD_COM        = 0xC0;   // | (reversed << 3)
    static constexpr uint8_t CMD_RESET      = 0xE2;
    static constexpr uint8_t CMD_BOOSTER    = 0xF8;   // + level (ST7565 / ST7567)
    static constexpr uint8_t CMD_APC0       = 0xFA;   // + TC << 7 | 0x10 | WA (UC1701 only)

    /** @brief True when the constructor arguments were valid. */
    bool valid() const { return _valid; }
    /** @brief Visible columns of the framebuffer. */
    uint16_t width() const { return _width; }
    /** @brief Rows of the framebuffer. */
    uint16_t height() const { return _height; }

    /** @brief Zero the framebuffer. Call show() to update the panel. */
    void clear();

    /** @brief Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *  @param x  Column, 0 .. width - 1.
     *  @param y  Row, 0 .. height - 1.
     *  @param on True to set the pixel, false to clear it.
     */
    void set_pixel(int16_t x, int16_t y, bool on = true);

    /** @brief Write the whole framebuffer to the display RAM (page + column command, then width data bytes per page). */
    void show();

protected:
    /** @param rr Regulation ratio code 0..7; any other value marks the object invalid. */
    ST756xCore(MonoOledBus& bus, ST756xVariant variant, uint16_t width, uint16_t height, uint8_t column_offset,
               uint8_t bias, uint8_t rr, uint8_t contrast, uint8_t booster, bool seg_reverse, bool com_reverse);

    void _sleep_ms(uint32_t ms);
    void _command(const uint8_t* bytes, size_t len);
    void _command1(uint8_t a);
    void _command2(uint8_t a, uint8_t b);
    void _write_page(uint8_t page, uint8_t column, const uint8_t* data, size_t len);
    void _show_page(uint8_t page);
    uint8_t _ram_column() const;
    uint8_t _bias_command() const;
    /** @brief False if the ratio / contrast combination exceeds the UC1701 VLCD limit. */
    bool _drive_ok(uint8_t rr, uint8_t contrast) const;
    /** @brief Booster command argument, or 0xFF when the chip has no such level. */
    uint8_t _booster_code(uint8_t level) const;
    /** @brief Send every cached setting (not display on/off and power control) as one stream. */
    void _send_settings();
    /** @brief Append the LCD drive settings (booster, ratio, volume, APC0) of the chip; returns the length. */
    size_t _drive_stream(uint8_t* out) const;
    /** @brief RR of a regulation ratio 3.0..6.5 in steps of 0.5, or 0xFF. */
    static uint8_t _ratio_code(float ratio);

    MonoOledBus&    _bus;
    ST756xVariant   _variant;
    bool            _valid;
    uint16_t        _width;
    uint16_t        _height;
    uint8_t         _pages;
    uint8_t         _offset;
    uint8_t         _bias;
    uint8_t         _rr;
    uint8_t         _contrast;
    uint8_t         _booster;
    bool            _seg_reverse;
    bool            _com_reverse;
    bool            _mx;
    bool            _my;
    uint8_t         _start_line;
    bool            _invert;
    bool            _all_on;
    bool            _display_on;
    bool            _sleeping;
    uint8_t         _power;
    uint8_t         _n_line;
    bool            _high_power;
    uint8_t         _apc0;
    uint8_t         _fb[WIDTH * (HEIGHT / 8)];
    MonoFramebuffer _canvas;

private:
    void _init_sequence();
};

/** @brief Methods of the Full classes: drawing, icon line, LCD drive, power, orientation, scroll, refresh. */
class ST756xFullCore : public ST756xCore {
public:
    /** @brief Return a framebuffer pixel; out-of-range coordinates read as false. */
    bool get_pixel(int16_t x, int16_t y) const;
    /** @brief Set (or clear) the whole framebuffer. */
    void fill(bool on = true);
    /** @brief Draw a Bresenham line into the framebuffer. */
    void draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1, bool on = true);
    /** @brief Draw a rectangle outline or a filled rectangle into the framebuffer. */
    void draw_rect(int16_t x, int16_t y, int16_t w, int16_t h, bool on = true, bool fill = false);
    /** @brief Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer.
     *  @param x            Left column of the bitmap.
     *  @param y            Top row; must be a multiple of 8.
     *  @param columns      Bitmap bytes, page row by page row.
     *  @param len          Number of bytes in @p columns.
     *  @param height_pages Number of 8-pixel-high rows of the bitmap.
     *  @return False (and nothing drawn) if @p y is not a multiple of 8.
     */
    bool blit(int16_t x, int16_t y, const uint8_t* columns, size_t len, uint8_t height_pages = 1);
    /** @brief Write one framebuffer page to the display RAM (cheaper partial update). */
    void show_page(uint8_t page);
    /** @brief Write the icon line (RAM page 8) at the same column mapping as show().
     *  @param columns @p len bytes; bit 0 of each switches the icon at that column.
     *  @param len     Must equal width().
     *  @return False if @p len differs from width().
     */
    bool write_icons(const uint8_t* columns, size_t len);

    /** @brief Set the electronic volume (fine contrast), 0..63. Note that the OLED drivers use 0..255.
     *  @return False if out of range (UC1701: also above the VLCD limit of the current ratio). */
    bool set_contrast(uint8_t value);
    /** @brief Set the LCD bias, 7 (1/7) or 9 (1/9). @return False otherwise. */
    bool set_bias(uint8_t bias);
    /** @brief Switch the internal booster, regulator and follower, for external LCD supplies. */
    void set_power(bool booster, bool regulator, bool follower);
    /** @brief Switch the display on or off (RAM and settings are kept). */
    void set_display(bool on);
    /** @brief Enter power save (display off, then all pixels on). Allow 250 ms before removing power. */
    void sleep();
    /** @brief Leave power save, switch the display on and wait 100 ms for the LCD voltage. */
    void wake();
    /** @brief Invert the displayed image without changing RAM. */
    void set_invert(bool on);
    /** @brief Force all pixels on (RAM unchanged). */
    void set_all_on(bool on);
    /** @brief Mirror columns and/or rows relative to the constructor orientation, then rewrite the picture. */
    void set_flip(bool horizontal, bool vertical);
    /** @brief Set the RAM line shown at COM0 (hardware vertical scroll), 0..63. */
    void set_start_line(uint8_t line);
    /** @brief Periodic refresh: software reset, every cached setting and power control, the picture. */
    void refresh();
    /** @brief Send raw bytes as one command stream. */
    void send_command(const uint8_t* bytes, size_t len);

protected:
    using ST756xCore::ST756xCore;
    /** @brief Send ratio code 0..7; false if out of range or above the VLCD limit. */
    bool _set_ratio_code(uint8_t rr);
};

/** @brief ST7565 / ST7567 additions of the Full classes: float regulation ratio and booster level. */
class ST7565FullCore : public ST756xFullCore {
public:
    /** @brief Set the regulator resistor ratio (coarse contrast), 3.0..6.5 in steps of 0.5.
     *  @return False if out of range. */
    bool set_regulation_ratio(float ratio);
    /** @brief Set the booster level: ST7565 4, 5 or 6 (must match the capacitor wiring), ST7567 4 or 5.
     *  @return False if the chip has no such level. */
    bool set_booster(uint8_t level);

protected:
    using ST756xFullCore::ST756xFullCore;
};

/** @brief ST7567-only methods of the Full classes (ST7567A silicon). */
class ST7567FullCore : public ST7565FullCore {
public:
    /** @brief Set N-line inversion over 1..32 lines, 0 = frame inversion. @return False if out of range. */
    bool set_n_line(uint8_t lines);
    /** @brief Switch the high-power mode through the extension command set. */
    void set_high_power(bool on);

protected:
    using ST7565FullCore::ST7565FullCore;
};

namespace st7565_detail {
/** Base-from-member: the transport must exist before the driver base class runs its initialisation. */
template <typename CONN>
struct SpiBusHolder {
    explicit SpiBusHolder(CONN& connection) : spi_bus(connection) {}
    MonoOledSpiBus<CONN, ST756xCore::WIDTH> spi_bus;
};
struct I2cBusHolder {
    explicit I2cBusHolder(Connection& connection) : i2c_bus(&connection) {}
    MonoOledI2CBus i2c_bus;
};
}  // namespace st7565_detail

/** @brief ST7565R 132 x 65 LCD controller-driver — minimal interface (4-wire SPI).
 *
 *  Drives a monochrome LCD (typically a 128 x 64 module such as the EA DOGM128) through a display
 *  connection (`DisplayConnectionBase` family): CS, D/C = A0, RES = RSTB. SPI mode 0. The chip cannot
 *  be read, so initialization cannot detect a missing display.
 *
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class ST7565Minimal : private st7565_detail::SpiBusHolder<CONN>, public ST756xCore {
public:
    /** @brief Construct the driver and run the initialization sequence (about 100 ms).
     *  @param connection       Display connection.
     *  @param width            Visible columns, 1..132.
     *  @param height           Rows, a multiple of 8, 8..64.
     *  @param column_offset    First SEG output wired to the panel.
     *  @param bias             LCD bias, 7 or 9.
     *  @param regulation_ratio 3.0..6.5 in steps of 0.5.
     *  @param contrast         Electronic volume 0..63.
     *  @param booster          Booster level 4, 5 or 6.
     *  @param seg_reverse      Reverse the SEG direction.
     *  @param com_reverse      Reverse the COM direction.
     */
    explicit ST7565Minimal(CONN& connection, uint16_t width = 128, uint16_t height = 64,
                           uint8_t column_offset = 4, uint8_t bias = 9, float regulation_ratio = 6.5f,
                           uint8_t contrast = 22, uint8_t booster = 4, bool seg_reverse = false,
                           bool com_reverse = true)
        : st7565_detail::SpiBusHolder<CONN>(connection),
          ST756xCore(this->spi_bus, ST756xVariant::ST7565, width, height, column_offset, bias, _ratio_code(regulation_ratio), contrast,
                     booster, seg_reverse, com_reverse) {}
};

/** @brief ST7565R LCD controller-driver — full interface (4-wire SPI).
 *
 *  Constructor arguments as for ST7565Minimal.
 *
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class ST7565Full : private st7565_detail::SpiBusHolder<CONN>, public ST7565FullCore {
public:
    explicit ST7565Full(CONN& connection, uint16_t width = 128, uint16_t height = 64,
                        uint8_t column_offset = 4, uint8_t bias = 9, float regulation_ratio = 6.5f,
                        uint8_t contrast = 22, uint8_t booster = 4, bool seg_reverse = false,
                        bool com_reverse = true)
        : st7565_detail::SpiBusHolder<CONN>(connection),
          ST7565FullCore(this->spi_bus, ST756xVariant::ST7565, width, height, column_offset, bias, _ratio_code(regulation_ratio), contrast,
                         booster, seg_reverse, com_reverse) {}
};

/** @brief ST7567A / ST7567S LCD controller-driver — minimal interface (I²C, 0x3C..0x3F).
 *
 *  There is no reset line on I²C: initialization starts with a software reset, and RSTB must be tied
 *  to a board reset or RC circuit. The plain ST7567 has no I²C interface; use ST7567SpiMinimal.
 */
class ST7567Minimal : private st7565_detail::I2cBusHolder, public ST756xCore {
public:
    /** @brief Construct the driver and run the initialization sequence (about 100 ms).
     *  Arguments as for ST7565Minimal; booster is 4 or 5. */
    explicit ST7567Minimal(Connection& connection, uint16_t width = 128, uint16_t height = 64,
                           uint8_t column_offset = 0, uint8_t bias = 9, float regulation_ratio = 5.0f,
                           uint8_t contrast = 32, uint8_t booster = 4, bool seg_reverse = false,
                           bool com_reverse = true)
        : st7565_detail::I2cBusHolder(connection),
          ST756xCore(i2c_bus, ST756xVariant::ST7567, width, height, column_offset, bias, _ratio_code(regulation_ratio), contrast, booster,
                     seg_reverse, com_reverse) {}
};

/** @brief ST7567A / ST7567S LCD controller-driver — full interface (I²C).
 *
 *  Constructor arguments as for ST7567Minimal.
 */
class ST7567Full : private st7565_detail::I2cBusHolder, public ST7567FullCore {
public:
    explicit ST7567Full(Connection& connection, uint16_t width = 128, uint16_t height = 64,
                        uint8_t column_offset = 0, uint8_t bias = 9, float regulation_ratio = 5.0f,
                        uint8_t contrast = 32, uint8_t booster = 4, bool seg_reverse = false,
                        bool com_reverse = true)
        : st7565_detail::I2cBusHolder(connection),
          ST7567FullCore(i2c_bus, ST756xVariant::ST7567, width, height, column_offset, bias, _ratio_code(regulation_ratio), contrast, booster,
                         seg_reverse, com_reverse) {}
};

/** @brief ST7567 over 4-wire SPI — minimal interface.
 *
 *  Constructor arguments as for ST7567Minimal.
 *
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class ST7567SpiMinimal : private st7565_detail::SpiBusHolder<CONN>, public ST756xCore {
public:
    explicit ST7567SpiMinimal(CONN& connection, uint16_t width = 128, uint16_t height = 64,
                              uint8_t column_offset = 0, uint8_t bias = 9, float regulation_ratio = 5.0f,
                              uint8_t contrast = 32, uint8_t booster = 4, bool seg_reverse = false,
                              bool com_reverse = true)
        : st7565_detail::SpiBusHolder<CONN>(connection),
          ST756xCore(this->spi_bus, ST756xVariant::ST7567, width, height, column_offset, bias, _ratio_code(regulation_ratio), contrast,
                     booster, seg_reverse, com_reverse) {}
};

/** @brief ST7567 over 4-wire SPI — full interface.
 *
 *  Constructor arguments as for ST7567Minimal.
 *
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class ST7567SpiFull : private st7565_detail::SpiBusHolder<CONN>, public ST7567FullCore {
public:
    explicit ST7567SpiFull(CONN& connection, uint16_t width = 128, uint16_t height = 64,
                           uint8_t column_offset = 0, uint8_t bias = 9, float regulation_ratio = 5.0f,
                           uint8_t contrast = 32, uint8_t booster = 4, bool seg_reverse = false,
                           bool com_reverse = true)
        : st7565_detail::SpiBusHolder<CONN>(connection),
          ST7567FullCore(this->spi_bus, ST756xVariant::ST7567, width, height, column_offset, bias, _ratio_code(regulation_ratio), contrast,
                         booster, seg_reverse, com_reverse) {}
};
