#pragma once
#include <stdint.h>
#include <stddef.h>
#include "MonoOledBase.h"

/** @brief Common base of the PCD8544 LCD drivers (Nokia 3310 / 5110 displays): framebuffer and settings cache.
 *
 *  Not used directly; see PCD8544Minimal and PCD8544Full.
 *
 *  All drawing goes into a 504-byte framebuffer (6 banks of 84 columns, bit 0 = top pixel of the
 *  bank) that lives inside the object; show() sends it to the display RAM. The chip cannot be read,
 *  so initialization cannot detect a missing display.
 *
 *  A blank screen usually means the contrast (LCD voltage VOP) is too low, a solid black one that it
 *  is too high; adjust the contrast first, then the bias. VLCD = 3.06 V + VOP * 0.06 V.
 *
 *  No heap allocation, no exceptions; invalid arguments are reported through valid().
 */
class PCD8544Core {
public:
    static constexpr uint16_t WIDTH  = 84;
    static constexpr uint16_t HEIGHT = 48;
    /** @brief Number of 8-pixel banks. */
    static constexpr uint8_t PAGES = 6;

    static constexpr uint8_t CMD_FUNCTION   = 0x20;   // | PD << 2 | V << 1 | H
    static constexpr uint8_t CMD_EXTENDED   = 0x21;   // function set with H = 1
    static constexpr uint8_t CMD_POWER_DOWN = 0x24;   // function set with PD = 1
    static constexpr uint8_t CMD_BLANK      = 0x08;
    static constexpr uint8_t CMD_ALL_ON     = 0x09;
    static constexpr uint8_t CMD_NORMAL     = 0x0C;
    static constexpr uint8_t CMD_INVERSE    = 0x0D;
    static constexpr uint8_t CMD_TEMP       = 0x04;   // | TC (H = 1)
    static constexpr uint8_t CMD_BIAS       = 0x10;   // | BS (H = 1)
    static constexpr uint8_t CMD_VOP        = 0x80;   // | VOP (H = 1)
    static constexpr uint8_t CMD_Y          = 0x40;   // | bank (H = 0)
    static constexpr uint8_t CMD_X          = 0x80;   // | column (H = 0)

    /** @brief True when the constructor arguments were valid. */
    bool valid() const { return _valid; }

    /** @brief Zero the framebuffer. Call show() to update the panel. */
    void clear();

    /** @brief Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *  @param x  Column, 0..83.
     *  @param y  Row, 0..47.
     *  @param on True to set the pixel, false to clear it.
     */
    void set_pixel(int16_t x, int16_t y, bool on = true);

    /** @brief Write the whole framebuffer to the display RAM (address 0, 0, then 504 data bytes). */
    void show();

protected:
    PCD8544Core(MonoOledBus& bus, uint8_t contrast, uint8_t bias, uint8_t temp_coefficient);

    void _command(const uint8_t* bytes, size_t len);
    void _command1(uint8_t a);
    /** @brief Send one extended-set instruction and return to the basic set. */
    void _extended(uint8_t value);
    void _set_address(uint8_t page);
    /** @brief `data == nullptr` writes zeros. */
    void _write_data(const uint8_t* data, size_t len);
    void _send_settings();
    /** @brief Display control byte of the cached state: blank wins over all-on, which wins over inverse. */
    uint8_t _mode() const;

    MonoOledBus&    _bus;
    bool            _valid;
    uint8_t         _contrast;
    uint8_t         _bias;
    uint8_t         _tc;
    bool            _display_on;
    bool            _invert;
    bool            _all_on;
    uint8_t         _fb[WIDTH * PAGES];
    MonoFramebuffer _canvas;
};

/** @brief Methods of the Full class: drawing, LCD drive, display modes, power-down, refresh. */
class PCD8544FullCore : public PCD8544Core {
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
     *  @param columns      Bitmap bytes, bank row by bank row.
     *  @param len          Number of bytes in @p columns.
     *  @param height_pages Number of 8-pixel-high rows of the bitmap.
     *  @return False (and nothing drawn) if @p y is not a multiple of 8.
     */
    bool blit(int16_t x, int16_t y, const uint8_t* columns, size_t len, uint8_t height_pages = 1);
    /** @brief Write one framebuffer bank (0..5) to the display RAM; other values are ignored. */
    void show_page(uint8_t page);

    /** @brief Set the LCD voltage VOP, 0..90 (0 switches the generator off). @return False if out of range. */
    bool set_contrast(uint8_t value);
    /** @brief Set the bias system BS, 0..7, giving 1/(11 - BS) bias. @return False if out of range. */
    bool set_bias(uint8_t bias);
    /** @brief Set the VLCD temperature coefficient, 0..3 (about 1, 9, 17, 24 mV/K). @return False if out of range. */
    bool set_temp_coefficient(uint8_t tc);
    /** @brief Blank the display, or restore the normal, inverse or all-on mode (RAM is kept). */
    void set_display(bool on);
    /** @brief Invert the image without changing RAM. While off or all-on only the cached state changes. */
    void set_invert(bool on);
    /** @brief Force all segments on (RAM unchanged). While off only the cached state changes. */
    void set_all_on(bool on);
    /** @brief Blank the display, zero the RAM (the framebuffer is kept) and enter power-down. */
    void sleep();
    /** @brief Leave power-down, rewrite the RAM from the framebuffer and restore the display mode. */
    void wake();
    /** @brief Hardware reset, every cached setting, the picture and the display mode. */
    void refresh();
    /** @brief Send raw command bytes. The caller must leave the basic instruction set (H = 0) selected. */
    void send_command(const uint8_t* bytes, size_t len);

protected:
    using PCD8544Core::PCD8544Core;
};

namespace pcd8544_detail {
/** Base-from-member: the transport must exist before the driver base class runs its initialisation. */
template <typename CONN>
struct SpiBusHolder {
    explicit SpiBusHolder(CONN& connection) : spi_bus(connection) {}
    MonoOledSpiBus<CONN, PCD8544Core::WIDTH> spi_bus;
};
}  // namespace pcd8544_detail

/** @brief PCD8544 48 x 84 LCD controller-driver — minimal interface (4-wire SPI).
 *
 *  Drives the Nokia 3310 / 5110 style display through a display connection
 *  (`DisplayConnectionBase` family): CS = SCE, D/C, RES. SPI mode 0, at most 4 MHz.
 *
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class PCD8544Minimal : private pcd8544_detail::SpiBusHolder<CONN>, public PCD8544Core {
public:
    /** @brief Construct the driver and run the initialization sequence.
     *  @param connection       Display connection.
     *  @param contrast         VOP 0..90 (60 is about 6.7 V, common module practice).
     *  @param bias             Bias system BS 0..7 (3 = 1/8 bias).
     *  @param temp_coefficient VLCD temperature coefficient 0..3.
     */
    explicit PCD8544Minimal(CONN& connection, uint8_t contrast = 60, uint8_t bias = 3, uint8_t temp_coefficient = 0)
        : pcd8544_detail::SpiBusHolder<CONN>(connection),
          PCD8544Core(this->spi_bus, contrast, bias, temp_coefficient) {}
};

/** @brief PCD8544 LCD controller-driver — full interface (4-wire SPI).
 *
 *  Constructor arguments as for PCD8544Minimal.
 *
 *  @tparam CONN Display connection class.
 */
template <typename CONN>
class PCD8544Full : private pcd8544_detail::SpiBusHolder<CONN>, public PCD8544FullCore {
public:
    explicit PCD8544Full(CONN& connection, uint8_t contrast = 60, uint8_t bias = 3, uint8_t temp_coefficient = 0)
        : pcd8544_detail::SpiBusHolder<CONN>(connection),
          PCD8544FullCore(this->spi_bus, contrast, bias, temp_coefficient) {}
};
