#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/DisplayConnectionBase.h"

/**
 * @file MipiDcsTft.h
 * @brief Shared base for colour TFT controllers of the MIPI DCS command family.
 *
 * See `specs/display/mipi_dcs_tft.md`. There is no driver for this file on its own:
 * chip classes derive from MipiTftMinimal and add MipiTftFullOps. The base has no
 * framebuffer; every drawing call writes straight to display RAM through an address
 * window. No heap and no exceptions: an invalid panel size or connection makes
 * valid() return false and every operation a no-op; out-of-range arguments make the
 * call do nothing.
 */

/** @brief Constants of one controller, supplied by the chip class. */
struct MipiTftConfig {
    uint16_t    ram_width;       ///< Controller RAM columns.
    uint16_t    ram_height;      ///< Controller RAM rows.
    PixelFormat format;          ///< Wire format of the pixel data.
    uint8_t     colmod;          ///< COLMOD value matching @c format.
    uint16_t    reset_wait_ms;   ///< Wait after the hardware reset.
    uint16_t    swreset_wait_ms; ///< Wait after SWRESET.
    uint16_t    slpout_wait_ms;  ///< Wait after SLPOUT.
    uint16_t    slpin_wait_ms;   ///< Wait after SLPIN.
};

/**
 * @brief Minimal interface of a MIPI DCS colour TFT controller.
 *
 * @tparam CONN Display connection class (`DisplayConnectionBase` family, BUSY = nullptr).
 */
template <typename CONN>
class MipiTftMinimal {
public:
    // Common RGB565 colours
    static constexpr uint16_t BLACK   = 0x0000;
    static constexpr uint16_t WHITE   = 0xFFFF;
    static constexpr uint16_t RED     = 0xF800;
    static constexpr uint16_t GREEN   = 0x07E0;
    static constexpr uint16_t BLUE    = 0x001F;
    static constexpr uint16_t YELLOW  = 0xFFE0;
    static constexpr uint16_t CYAN    = 0x07FF;
    static constexpr uint16_t MAGENTA = 0xF81F;

    // DCS commands
    static constexpr uint8_t CMD_SWRESET = 0x01;
    static constexpr uint8_t CMD_SLPIN   = 0x10;
    static constexpr uint8_t CMD_SLPOUT  = 0x11;
    static constexpr uint8_t CMD_PTLON   = 0x12;
    static constexpr uint8_t CMD_NORON   = 0x13;
    static constexpr uint8_t CMD_INVOFF  = 0x20;
    static constexpr uint8_t CMD_INVON   = 0x21;
    static constexpr uint8_t CMD_GAMSET  = 0x26;
    static constexpr uint8_t CMD_DISPOFF = 0x28;
    static constexpr uint8_t CMD_DISPON  = 0x29;
    static constexpr uint8_t CMD_CASET   = 0x2A;
    static constexpr uint8_t CMD_RASET   = 0x2B;
    static constexpr uint8_t CMD_RAMWR   = 0x2C;
    static constexpr uint8_t CMD_PTLAR   = 0x30;
    static constexpr uint8_t CMD_VSCRDEF = 0x33;
    static constexpr uint8_t CMD_TEOFF   = 0x34;
    static constexpr uint8_t CMD_TEON    = 0x35;
    static constexpr uint8_t CMD_MADCTL  = 0x36;
    static constexpr uint8_t CMD_VSCSAD  = 0x37;
    static constexpr uint8_t CMD_IDMOFF  = 0x38;
    static constexpr uint8_t CMD_IDMON   = 0x39;
    static constexpr uint8_t CMD_COLMOD  = 0x3A;
    static constexpr uint8_t CMD_RDID1   = 0xDA;

    /** @brief Pack 8-bit R, G, B into RGB565. */
    static constexpr uint16_t color565(uint8_t r, uint8_t g, uint8_t b) {
        return static_cast<uint16_t>(((r & 0xF8) << 8) | ((g & 0xFC) << 3) | (b >> 3));
    }

    /** @brief True when the panel fits the controller RAM, rotation is 0..3 and the connection is valid. */
    bool valid() const { return _valid; }

    /** @brief Logical width at the current rotation. */
    uint16_t width() const { return _width; }
    /** @brief Logical height at the current rotation. */
    uint16_t height() const { return _height; }

    /** @brief Fill the whole screen with one RGB565 colour. */
    void fill(uint16_t color) { fill_rect(0, 0, _width, _height, color); }

    /**
     * @brief Fill a rectangle, clipped to the screen; nothing is sent if it is off screen.
     * @param x     Left column.
     * @param y     Top row.
     * @param w     Width in pixels.
     * @param h     Height in pixels.
     * @param color RGB565 colour.
     */
    void fill_rect(int32_t x, int32_t y, int32_t w, int32_t h, uint16_t color) {
        if (!_valid || !clip(x, y, w, h)) return;
        set_window(x, y, w, h);
        _connection.beginWrite(CMD_RAMWR);
        _connection.sendFill(color, static_cast<uint32_t>(w) * static_cast<uint32_t>(h), _config.format);
        _connection.endWrite();
    }

    /** @brief Set one pixel; ignored outside the screen. */
    void draw_pixel(int16_t x, int16_t y, uint16_t color) { fill_rect(x, y, 1, 1, color); }

    /**
     * @brief Copy an RGB565 big-endian byte bitmap to the screen, clipped to the screen.
     * @param x    Left column.
     * @param y    Top row.
     * @param w    Bitmap width in pixels.
     * @param h    Bitmap height in pixels.
     * @param data w * h pixels row by row, high byte first.
     * @param len  Size of @p data in bytes.
     * @return false if @p data is null or holds fewer than w * h pixels (nothing is sent).
     */
    bool blit(int16_t x, int16_t y, int16_t w, int16_t h, const uint8_t* data, size_t len) {
        return blit_elements(x, y, w, h, data, len, 2);
    }

    /**
     * @brief Copy a bitmap of 16-bit host RGB565 values to the screen, clipped to the screen.
     * @param count Number of values in @p pixels.
     * @return false if @p pixels is null or holds fewer than w * h values (nothing is sent).
     */
    bool blit(int16_t x, int16_t y, int16_t w, int16_t h, const uint16_t* pixels, size_t count) {
        return blit_elements(x, y, w, h, pixels, count, 1);
    }

    /** @brief Switch the display on (DISPON). */
    void display_on() { command(CMD_DISPON); }

    /** @brief Blank the display (DISPOFF); the RAM content is kept. */
    void display_off() { command(CMD_DISPOFF); }

    /** @brief Switch the module backlight (no effect without a BL pin on the connection). */
    void set_backlight(bool on) {
        if (_valid) _connection.setBacklight(on);
    }

protected:
    /**
     * @brief Store the geometry; the chip class then calls begin().
     *
     * @param x_offset RAM column of the first visible pixel, or -1 to centre the panel.
     * @param y_offset RAM row of the first visible pixel, or -1 to centre the panel.
     * @param mirror_x Flip the MX bit of MADCTL in every rotation; only for panels centred
     *                 on the RAM width, else the driver is invalid.
     */
    MipiTftMinimal(CONN& connection, const MipiTftConfig& config, uint16_t width, uint16_t height,
                   int16_t x_offset, int16_t y_offset, uint8_t rotation, bool bgr,
                   bool mirror_x = false)
        : _connection(connection), _config(config), _panel_width(width), _panel_height(height),
          _x0(0), _y0(0), _width(0), _height(0), _col(0), _row(0), _rotation(0), _bgr(bgr),
          _mirror_x(mirror_x), _valid(false) {
        int32_t x0 = x_offset < 0 ? (static_cast<int32_t>(config.ram_width) - width) / 2 : x_offset;
        int32_t y0 = y_offset < 0 ? (static_cast<int32_t>(config.ram_height) - height) / 2 : y_offset;
        if (width < 1 || height < 1 || x0 < 0 || y0 < 0 || rotation > 3
                || x0 + width > config.ram_width || y0 + height > config.ram_height
                || (mirror_x && 2 * x0 + width != config.ram_width)
                || !connection.valid()) {
            return;
        }
        _x0 = static_cast<uint16_t>(x0);
        _y0 = static_cast<uint16_t>(y0);
        _valid = true;
        apply_rotation(rotation);
    }

    /**
     * @brief Run the initialization sequence.
     * @param invert     Send INVON (true) or INVOFF (false).
     * @param init_extra Callable sending the chip's vendor commands.
     */
    template <typename EXTRA>
    void begin(bool invert, EXTRA init_extra) {
        if (!_valid) return;
        _connection.setBacklight(false);
        _connection.reset();
        _connection.delay(_config.reset_wait_ms);
        command(CMD_SWRESET);
        _connection.delay(_config.swreset_wait_ms);
        command(CMD_SLPOUT);
        _connection.delay(_config.slpout_wait_ms);
        command1(CMD_COLMOD, _config.colmod);
        send_madctl();
        command(invert ? CMD_INVON : CMD_INVOFF);
        init_extra();
        command(CMD_NORON);
        fill(BLACK);
        command(CMD_DISPON);
        _connection.setBacklight(true);
    }

    void apply_rotation(uint8_t rotation) {
        uint16_t rest_x = static_cast<uint16_t>(_config.ram_width - _panel_width - _x0);
        uint16_t rest_y = static_cast<uint16_t>(_config.ram_height - _panel_height - _y0);
        _rotation = rotation;
        switch (rotation) {
            case 0:  _width = _panel_width;  _height = _panel_height; _col = _x0;    _row = _y0;    break;
            case 1:  _width = _panel_height; _height = _panel_width;  _col = _y0;    _row = rest_x; break;
            case 2:  _width = _panel_width;  _height = _panel_height; _col = rest_x; _row = rest_y; break;
            default: _width = _panel_height; _height = _panel_width;  _col = rest_y; _row = _x0;    break;
        }
    }

    void send_madctl() {
        static const uint8_t bits[4] = {0x00, 0x60, 0xC0, 0xA0};
        uint8_t value = static_cast<uint8_t>(bits[_rotation] ^ (_mirror_x ? 0x40 : 0));
        command1(CMD_MADCTL, static_cast<uint8_t>(value | (_bgr ? 0x08 : 0)));
    }

    void command(uint8_t cmd) {
        if (_valid) _connection.sendCommand(cmd);
    }

    void command1(uint8_t cmd, uint8_t value) {
        if (_valid) _connection.sendCommand(cmd, &value, 1);
    }

    /** @brief Send a command with up to three 16-bit big-endian parameters. */
    void command16(uint8_t cmd, const uint16_t* values, size_t count) {
        uint8_t params[6] = {0, 0, 0, 0, 0, 0};
        for (size_t i = 0; i < count; i++) {
            params[2 * i] = static_cast<uint8_t>(values[i] >> 8);
            params[2 * i + 1] = static_cast<uint8_t>(values[i] & 0xFF);
        }
        if (_valid) _connection.sendCommand(cmd, params, 2 * count);
    }

    void set_window(int32_t x, int32_t y, int32_t w, int32_t h) {
        uint16_t columns[2] = {static_cast<uint16_t>(x + _col), static_cast<uint16_t>(x + _col + w - 1)};
        uint16_t rows[2] = {static_cast<uint16_t>(y + _row), static_cast<uint16_t>(y + _row + h - 1)};
        command16(CMD_CASET, columns, 2);
        command16(CMD_RASET, rows, 2);
    }

    /** @brief Intersect a rectangle with the screen; false when nothing is left. */
    bool clip(int32_t& x, int32_t& y, int32_t& w, int32_t& h) const {
        if (w <= 0 || h <= 0) return false;
        int32_t x1 = x + w < _width ? x + w : _width;
        int32_t y1 = y + h < _height ? y + h : _height;
        if (x < 0) x = 0;
        if (y < 0) y = 0;
        w = x1 - x;
        h = y1 - y;
        return w > 0 && h > 0;
    }

    template <typename T>
    bool blit_elements(int32_t x, int32_t y, int32_t w, int32_t h, const T* data, size_t len,
                       uint8_t unit) {
        if (w <= 0 || h <= 0) return true;
        if (data == nullptr
                || static_cast<uint32_t>(len) / unit < static_cast<uint32_t>(w) * static_cast<uint32_t>(h)) {
            return false;
        }
        int32_t cx = x, cy = y, cw = w, ch = h;
        if (!_valid || !clip(cx, cy, cw, ch)) return true;
        set_window(cx, cy, cw, ch);
        _connection.beginWrite(CMD_RAMWR);
        const T* src = data + (static_cast<size_t>(cy - y) * w + (cx - x)) * unit;
        uint32_t total = static_cast<uint32_t>(cw) * static_cast<uint32_t>(ch) * unit;
        if (cw == w && total <= 0xFFFFu) {
            _connection.sendPixels(src, static_cast<size_t>(total), _config.format);
        } else {
            for (int32_t row = 0; row < ch; row++) {
                _connection.sendPixels(src, static_cast<size_t>(cw) * unit, _config.format);
                src += static_cast<size_t>(w) * unit;
            }
        }
        _connection.endWrite();
        return true;
    }

    CONN&         _connection;
    MipiTftConfig _config;
    uint16_t      _panel_width;
    uint16_t      _panel_height;
    uint16_t      _x0;
    uint16_t      _y0;
    uint16_t      _width;
    uint16_t      _height;
    uint16_t      _col;
    uint16_t      _row;
    uint8_t       _rotation;
    bool          _bgr;
    bool          _mirror_x;
    bool          _valid;
};

/**
 * @brief Generic Full operations of a MIPI DCS TFT, added on top of a chip's Minimal class.
 *
 * @tparam Base The chip's Minimal class.
 */
template <typename Base>
class MipiTftFullOps : public Base {
public:
    using Base::Base;

    /** @brief Change the orientation, 0..3 clockwise quarter turns. The screen is not redrawn. */
    void set_rotation(uint8_t rotation) {
        if (!this->_valid || rotation > 3) return;
        this->apply_rotation(rotation);
        this->send_madctl();
    }

    /** @brief Select a blue-green-red colour filter (@p bgr true) or red-green-blue. */
    void set_color_order(bool bgr) {
        this->_bgr = bgr;
        this->send_madctl();
    }

    /** @brief Raw controller inversion state: INVON or INVOFF. */
    void set_inversion(bool on) { this->command(on ? Base::CMD_INVON : Base::CMD_INVOFF); }

    /** @brief Horizontal line of @p length pixels starting at (x, y). */
    void draw_hline(int16_t x, int16_t y, int16_t length, uint16_t color) {
        this->fill_rect(x, y, length, 1, color);
    }

    /** @brief Vertical line of @p length pixels starting at (x, y). */
    void draw_vline(int16_t x, int16_t y, int16_t length, uint16_t color) {
        this->fill_rect(x, y, 1, length, color);
    }

    /** @brief Bresenham line; horizontal and vertical runs are sent as one window. */
    void draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1, uint16_t color) {
        int32_t dx = x1 > x0 ? static_cast<int32_t>(x1) - x0 : static_cast<int32_t>(x0) - x1;
        int32_t dy = y1 > y0 ? static_cast<int32_t>(y0) - y1 : static_cast<int32_t>(y1) - y0;   // -|dy|
        int32_t sx = x0 < x1 ? 1 : -1;
        int32_t sy = y0 < y1 ? 1 : -1;
        int32_t err = dx + dy;
        int32_t x = x0, y = y0, run_x = x0, run_y = y0;
        bool x_major = dx >= -dy;
        for (;;) {
            bool done = x == x1 && y == y1;
            int32_t nx = x, ny = y;
            if (!done) {
                int32_t e2 = 2 * err;
                if (e2 >= dy) { err += dy; nx += sx; }
                if (e2 <= dx) { err += dx; ny += sy; }
            }
            if (done || (x_major ? ny != y : nx != x)) {
                this->fill_rect(run_x < x ? run_x : x, run_y < y ? run_y : y,
                                (x > run_x ? x - run_x : run_x - x) + 1,
                                (y > run_y ? y - run_y : run_y - y) + 1, color);
                run_x = nx;
                run_y = ny;
            }
            if (done) return;
            x = nx;
            y = ny;
        }
    }

    /** @brief Rectangle: one-pixel outline, or filled when @p fill. */
    void draw_rect(int16_t x, int16_t y, int16_t w, int16_t h, uint16_t color, bool fill = false) {
        if (fill) {
            this->fill_rect(x, y, w, h, color);
            return;
        }
        if (w <= 0 || h <= 0) return;
        this->fill_rect(x, y, w, 1, color);
        if (h > 1) this->fill_rect(x, static_cast<int32_t>(y) + h - 1, w, 1, color);
        if (h > 2) {
            this->fill_rect(x, static_cast<int32_t>(y) + 1, 1, h - 2, color);
            if (w > 1) this->fill_rect(static_cast<int32_t>(x) + w - 1, static_cast<int32_t>(y) + 1, 1, h - 2, color);
        }
    }

    /**
     * @brief Set the window and open a memory write; no other driver call until end_pixels().
     * @return false (nothing is sent) if the window does not lie inside the screen.
     */
    bool begin_pixels(int16_t x, int16_t y, int16_t w, int16_t h) {
        if (!this->_valid || x < 0 || y < 0 || w < 1 || h < 1
                || static_cast<int32_t>(x) + w > this->_width || static_cast<int32_t>(y) + h > this->_height) {
            return false;
        }
        this->set_window(x, y, w, h);
        this->_connection.beginWrite(Base::CMD_RAMWR);
        return true;
    }

    /** @brief Append big-endian RGB565 bytes (@p len even) to the open memory write. */
    void write_pixels(const uint8_t* data, size_t len) {
        if (this->_valid) this->_connection.sendPixels(data, len, this->_config.format);
    }

    /** @brief Append @p count 16-bit host RGB565 values to the open memory write. */
    void write_pixels(const uint16_t* pixels, size_t count) {
        if (this->_valid) this->_connection.sendPixels(pixels, count, this->_config.format);
    }

    /** @brief Close the memory write opened by begin_pixels(). */
    void end_pixels() {
        if (this->_valid) this->_connection.endWrite();
    }

    /**
     * @brief Define fixed rows at the top and bottom; the rows between them scroll.
     *
     * Only in rotation 0, and at least one scrolling row must remain.
     */
    void set_scroll_area(uint16_t top = 0, uint16_t bottom = 0) {
        if (!this->_valid || this->_rotation != 0
                || static_cast<uint32_t>(top) + bottom >= this->_height) return;
        uint16_t rows = static_cast<uint16_t>(this->_height - top - bottom);
        uint16_t tfa = static_cast<uint16_t>(this->_y0 + top);
        _scroll_top = top;
        _scroll_rows = rows;
        uint16_t values[3] = {tfa, rows, static_cast<uint16_t>(this->_config.ram_height - tfa - rows)};
        this->command16(Base::CMD_VSCRDEF, values, 3);
    }

    /** @brief Scroll the scroll area by @p offset rows (wraps). Only in rotation 0. */
    void scroll(int32_t offset) {
        if (!this->_valid || this->_rotation != 0) return;
        int32_t rows = _scroll_rows != 0 ? _scroll_rows : this->_height;
        int32_t wrapped = offset % rows;
        if (wrapped < 0) wrapped += rows;
        uint16_t line = static_cast<uint16_t>(this->_y0 + _scroll_top + wrapped);
        this->command16(Base::CMD_VSCSAD, &line, 1);
    }

    /** @brief Leave scroll mode. */
    void scroll_off() {
        this->command(Base::CMD_NORON);
        uint16_t line = 0;
        this->command16(Base::CMD_VSCSAD, &line, 1);
    }

    /** @brief Partial mode showing only panel rows first_row..last_row. Only in rotation 0. */
    void set_partial_area(uint16_t first_row, uint16_t last_row) {
        if (!this->_valid || this->_rotation != 0 || first_row > last_row || last_row >= this->_height) return;
        uint16_t values[2] = {static_cast<uint16_t>(this->_y0 + first_row),
                              static_cast<uint16_t>(this->_y0 + last_row)};
        this->command16(Base::CMD_PTLAR, values, 2);
        this->command(Base::CMD_PTLON);
    }

    /** @brief Return to normal display mode. */
    void partial_off() { this->command(Base::CMD_NORON); }

    /** @brief Idle mode (8 colours) on or off. */
    void set_idle(bool on) { this->command(on ? Base::CMD_IDMON : Base::CMD_IDMOFF); }

    /** @brief Tearing-effect output; @p hblank also pulses on every H-blank. */
    void set_tearing(bool on, bool hblank = false) {
        if (on) this->command1(Base::CMD_TEON, hblank ? 1 : 0);
        else    this->command(Base::CMD_TEOFF);
    }

    /** @brief Select built-in gamma curve 1..4. */
    void set_gamma_curve(uint8_t curve) {
        if (curve < 1 || curve > 4) return;
        this->command1(Base::CMD_GAMSET, static_cast<uint8_t>(1 << (curve - 1)));
    }

    /** @brief Backlight off, display off, then sleep mode. */
    void sleep() {
        if (!this->_valid) return;
        this->_connection.setBacklight(false);
        this->command(Base::CMD_DISPOFF);
        this->command(Base::CMD_SLPIN);
        this->_connection.delay(this->_config.slpin_wait_ms);
    }

    /** @brief Leave sleep mode, display on, backlight on. */
    void wake() {
        if (!this->_valid) return;
        this->command(Base::CMD_SLPOUT);
        this->_connection.delay(this->_config.slpout_wait_ms);
        this->command(Base::CMD_DISPON);
        this->_connection.setBacklight(true);
    }

    /**
     * @brief Read the identification bytes RDID1..RDID3.
     * @param id Receives ID1, ID2, ID3.
     * @return false if the connection is wired SIMPLEX (needs a half-duplex wire mode).
     */
    bool read_id(uint8_t id[3]) {
        if (!this->_valid) return false;
        for (uint8_t i = 0; i < 3; i++) {
            if (this->_connection.wireMode() == DisplayWireMode::kSimplex) return false;
            this->command(static_cast<uint8_t>(Base::CMD_RDID1 + i));
            if (!this->_connection.readData(&id[i], 1)) return false;
        }
        return true;
    }

    /** @brief Send a raw command with optional parameter bytes (escape hatch). */
    void send_command(uint8_t cmd, const uint8_t* params = nullptr, size_t len = 0) {
        if (this->_valid) this->_connection.sendCommand(cmd, params, len);
    }

private:
    uint16_t _scroll_top = 0;
    uint16_t _scroll_rows = 0;
};
