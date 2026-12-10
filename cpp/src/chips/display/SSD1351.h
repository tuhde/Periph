#pragma once
#include <stdint.h>
#include <stddef.h>

/**
 * @brief SSD1351 128 x 128 RGB OLED controller — minimal interface.
 *
 * Drives a 128 x 128 (or 128 x 96) 65k-colour OLED module over 4-wire SPI. The
 * picture is kept in a caller-supplied RGB565 framebuffer (width x height x 2
 * bytes, high byte first; 32 768 bytes at 128 x 128) and sent to the display
 * RAM by show().
 *
 * The connection is a display connection (`DisplayConnectionBase` family, see
 * `specs/transport_display.md`) with no BUSY pin (pass `nullptr`). Unlike the
 * SSD1331, the SSD1351 takes command parameters with D/C# high, so the driver
 * sends `sendCommand(cmd, params, len)` and writes RAM as
 * `sendCommand(0x5C, pixels, n)`. After reset the commands 0xA2, 0xB1, 0xB3,
 * 0xBB and 0xBE are locked; the initialisation unlocks them with `0xFD 0xB1`.
 * The driver needs `valid()`, `reset()`, `delay(ms)`, `sendCommand()` and
 * `sendData()` from the connection.
 *
 * No heap allocation and no exceptions: failures (null or too small buffer,
 * invalid size, invalid connection) are reported through valid().
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class SSD1351Minimal {
public:
    static constexpr uint16_t WIDTH  = 128;
    static constexpr uint16_t HEIGHT = 128;
    /** @brief Bytes the framebuffer needs at the default 128 x 128. */
    static constexpr size_t BUFFER_SIZE = static_cast<size_t>(WIDTH) * HEIGHT * 2;

    // Commands
    static constexpr uint8_t CMD_COLUMN       = 0x15;
    static constexpr uint8_t CMD_ROW          = 0x75;
    static constexpr uint8_t CMD_WRITE_RAM    = 0x5C;
    static constexpr uint8_t CMD_REMAP        = 0xA0;
    static constexpr uint8_t CMD_START_LINE   = 0xA1;
    static constexpr uint8_t CMD_OFFSET       = 0xA2;
    static constexpr uint8_t CMD_MODE         = 0xA4;   // + 0 off, 1 on, 2 normal, 3 inverse
    static constexpr uint8_t CMD_MODE_NORMAL  = 0xA6;
    static constexpr uint8_t CMD_FUNCTION     = 0xAB;
    static constexpr uint8_t CMD_DISPLAY_OFF  = 0xAE;
    static constexpr uint8_t CMD_DISPLAY_ON   = 0xAF;
    static constexpr uint8_t CMD_PHASE        = 0xB1;
    static constexpr uint8_t CMD_CLOCK        = 0xB3;
    static constexpr uint8_t CMD_VSL          = 0xB4;
    static constexpr uint8_t CMD_GPIO         = 0xB5;
    static constexpr uint8_t CMD_PRECHARGE2   = 0xB6;
    static constexpr uint8_t CMD_GRAY_TABLE   = 0xB8;
    static constexpr uint8_t CMD_GRAY_LINEAR  = 0xB9;
    static constexpr uint8_t CMD_PRECHARGE_V  = 0xBB;
    static constexpr uint8_t CMD_VCOMH        = 0xBE;
    static constexpr uint8_t CMD_CONTRAST     = 0xC1;
    static constexpr uint8_t CMD_MASTER       = 0xC7;
    static constexpr uint8_t CMD_MUX          = 0xCA;
    static constexpr uint8_t CMD_LOCK         = 0xFD;
    static constexpr uint8_t CMD_SCROLL_SETUP = 0x96;
    static constexpr uint8_t CMD_SCROLL_STOP  = 0x9E;
    static constexpr uint8_t CMD_SCROLL_START = 0x9F;

    // Common RGB565 colours
    static constexpr uint16_t BLACK   = 0x0000;
    static constexpr uint16_t WHITE   = 0xFFFF;
    static constexpr uint16_t RED     = 0xF800;
    static constexpr uint16_t GREEN   = 0x07E0;
    static constexpr uint16_t BLUE    = 0x001F;
    static constexpr uint16_t YELLOW  = 0xFFE0;
    static constexpr uint16_t CYAN    = 0x07FF;
    static constexpr uint16_t MAGENTA = 0xF81F;

    /** @brief Pack 8-bit R, G, B into RGB565. */
    static constexpr uint16_t rgb(uint8_t r, uint8_t g, uint8_t b) {
        return static_cast<uint16_t>(((r & 0xF8) << 8) | ((g & 0xFC) << 3) | (b >> 3));
    }

    /**
     * @brief Construct the driver and run the initialisation sequence.
     *
     * Hardware reset (100 ms settle), unlock (`0xFD 0x12`, `0xFD 0xB1`), display
     * off, multiplex `height`, start line and offset 0, re-map, linear gray table,
     * reset contrast and master contrast, normal display, RAM cleared, display on
     * and a 200 ms wait. The framebuffer is set to black.
     *
     * @param connection  Display connection (CS#, D/C#, RES#; no BUSY).
     * @param buffer      Framebuffer, at least width x height x 2 bytes.
     * @param buffer_size Size of @p buffer in bytes.
     * @param width       Visible columns, 1..128.
     * @param height      Visible rows, 16..128 (96 for the 1.27inch module).
     * @param remap       Re-map / colour depth byte (default 0x44: 65k, colour sequence swapped).
     */
    SSD1351Minimal(CONN& connection, uint8_t* buffer, size_t buffer_size,
                   uint16_t width = WIDTH, uint16_t height = HEIGHT, uint8_t remap = 0x44)
        : _connection(connection), _fb(buffer), _width(width), _height(height), _remap(remap),
          _deep(false), _valid(true) {
        if (_fb == nullptr || width < 1 || width > 128 || height < 16 || height > 128 ||
            buffer_size < static_cast<size_t>(width) * height * 2 || !_connection.valid()) {
            _valid = false;
            return;
        }
        clear(BLACK);
        _init_sequence();
    }

    /** @brief True when construction succeeded. */
    bool valid() const { return _valid; }

    /** @brief Visible columns. */
    uint16_t width() const { return _width; }
    /** @brief Visible rows. */
    uint16_t height() const { return _height; }

    /**
     * @brief Fill the framebuffer with one colour. The display is unchanged until show().
     * @param color RGB565 colour (default black).
     */
    void clear(uint16_t color = BLACK) {
        if (_fb == nullptr) return;
        uint8_t hi = static_cast<uint8_t>(color >> 8);
        uint8_t lo = static_cast<uint8_t>(color & 0xFF);
        size_t n = static_cast<size_t>(_width) * _height * 2;
        for (size_t i = 0; i < n; i += 2) {
            _fb[i] = hi;
            _fb[i + 1] = lo;
        }
    }

    /**
     * @brief Set one framebuffer pixel. Out-of-range coordinates are ignored.
     * @param x     Column 0..width - 1.
     * @param y     Row 0..height - 1.
     * @param color RGB565 colour (default white).
     */
    void set_pixel(int16_t x, int16_t y, uint16_t color = WHITE) {
        if (!_valid || x < 0 || y < 0 || x >= _width || y >= _height) return;
        size_t i = (static_cast<size_t>(y) * _width + x) * 2;
        _fb[i] = static_cast<uint8_t>(color >> 8);
        _fb[i + 1] = static_cast<uint8_t>(color & 0xFF);
    }

    /**
     * @brief Send the whole framebuffer to the display RAM.
     *
     * Sets the column and row windows and writes the framebuffer with one
     * Write RAM (`0x5C`) command.
     */
    void show() {
        if (!_valid) return;
        _window(0, 0, static_cast<uint8_t>(_width - 1), static_cast<uint8_t>(_height - 1));
        _connection.sendCommand(CMD_WRITE_RAM, _fb, static_cast<size_t>(_width) * _height * 2);
    }

    /** @brief Switch the display on (`0xAF`); the RAM content is shown. */
    void display_on() { _cmd(CMD_DISPLAY_ON); }
    /** @brief Switch the display off (`0xAE`); the RAM content is kept. */
    void display_off() { _cmd(CMD_DISPLAY_OFF); }

protected:
    /** @brief A command with up to 63 parameter bytes (parameters with D/C# high). */
    void _cmd(uint8_t c) { if (_valid) _connection.sendCommand(c); }
    void _cmd(uint8_t c, uint8_t a) { if (_valid) _connection.sendCommand(c, &a, 1); }
    void _cmd(uint8_t c, uint8_t a, uint8_t b) {
        if (!_valid) return;
        const uint8_t p[2] = {a, b};
        _connection.sendCommand(c, p, 2);
    }
    void _cmd(uint8_t c, const uint8_t* p, size_t n) { if (_valid) _connection.sendCommand(c, p, n); }

    /** @brief Set the column and row window for following pixel data. */
    void _window(uint8_t x0, uint8_t y0, uint8_t x1, uint8_t y1) {
        _cmd(CMD_COLUMN, x0, x1);
        _cmd(CMD_ROW, y0, y1);
    }

    /** @brief Initialisation sequence of the datasheet's power-on flow. */
    void _init_sequence() {
        _connection.reset();
        _connection.delay(100);
        _cmd(CMD_LOCK, 0x12);
        _cmd(CMD_LOCK, 0xB1);
        _cmd(CMD_DISPLAY_OFF);
        _cmd(CMD_MUX, static_cast<uint8_t>(_height - 1));
        _cmd(CMD_START_LINE, 0x00);
        _cmd(CMD_OFFSET, 0x00);
        _cmd(CMD_REMAP, _remap);
        _cmd(CMD_GRAY_LINEAR);
        const uint8_t contrast[3] = {0x8A, 0x51, 0x8A};
        _cmd(CMD_CONTRAST, contrast, 3);
        _cmd(CMD_MASTER, 0x0F);
        _cmd(CMD_MODE_NORMAL);
        _window(0, 0, 127, 127);
        static const uint8_t zeros[256] = {0};
        _connection.sendCommand(CMD_WRITE_RAM, zeros, sizeof(zeros));
        for (int i = 1; i < 128; i++) _connection.sendData(zeros, sizeof(zeros));
        _cmd(CMD_DISPLAY_ON);
        _connection.delay(200);
    }

    CONN&    _connection;
    uint8_t* _fb;
    uint16_t _width;
    uint16_t _height;
    uint8_t  _remap;
    bool     _deep;
    bool     _valid;
};

/**
 * @brief SSD1351 128 x 128 RGB OLED controller — full interface.
 *
 * Extends SSD1351Minimal with software drawing into the framebuffer (the chip
 * has no drawing engine), partial transfers, per-colour and master contrast,
 * display mode, re-map / flip / colour order, start line, offset, MUX ratio,
 * clock, phase length, pre-charge, VCOMH, gray scale table, VSL source, VDD
 * regulator, GPIO, command lock, hardware horizontal scrolling and sleep.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class SSD1351Full : public SSD1351Minimal<CONN> {
public:
    typedef SSD1351Minimal<CONN> Base;

    /** @brief Display mode values for set_display_mode(). */
    enum Mode : uint8_t { MODE_OFF = 0, MODE_ON = 1, MODE_NORMAL = 2, MODE_INVERSE = 3 };

    SSD1351Full(CONN& connection, uint8_t* buffer, size_t buffer_size,
                uint16_t width = Base::WIDTH, uint16_t height = Base::HEIGHT, uint8_t remap = 0x44)
        : Base(connection, buffer, buffer_size, width, height, remap) {}

    // ---- framebuffer ---------------------------------------------------------------------

    /** @brief RGB565 colour of one framebuffer pixel (0 when out of range). */
    uint16_t get_pixel(int16_t x, int16_t y) const {
        if (!this->_valid || x < 0 || y < 0 || x >= this->_width || y >= this->_height) return 0;
        size_t i = (static_cast<size_t>(y) * this->_width + x) * 2;
        return static_cast<uint16_t>((this->_fb[i] << 8) | this->_fb[i + 1]);
    }

    /** @brief Set the whole framebuffer to one colour (same as clear()). */
    void fill(uint16_t color) { this->clear(color); }

    /** @brief Software line into the framebuffer (Bresenham). */
    void draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1, uint16_t color = Base::WHITE) {
        int16_t dx = x1 > x0 ? x1 - x0 : x0 - x1;
        int16_t dy = y1 > y0 ? y0 - y1 : y1 - y0;   // negative |dy|
        int16_t sx = x0 < x1 ? 1 : -1;
        int16_t sy = y0 < y1 ? 1 : -1;
        int16_t err = dx + dy;
        for (;;) {
            this->set_pixel(x0, y0, color);
            if (x0 == x1 && y0 == y1) break;
            int16_t e2 = static_cast<int16_t>(2 * err);
            if (e2 >= dy) { err += dy; x0 += sx; }
            if (e2 <= dx) { err += dx; y0 += sy; }
        }
    }

    /** @brief Software rectangle (outline, or filled when @p fill) into the framebuffer. */
    void draw_rect(int16_t x, int16_t y, int16_t w, int16_t h, uint16_t color = Base::WHITE, bool fill = false) {
        if (w <= 0 || h <= 0) return;
        for (int16_t j = 0; j < h; j++)
            for (int16_t i = 0; i < w; i++)
                if (fill || i == 0 || j == 0 || i == w - 1 || j == h - 1)
                    this->set_pixel(x + i, y + j, color);
    }

    /** @brief Copy a w x h RGB565 bitmap (two bytes per pixel, high byte first, row-major) to (x, y). */
    void blit(int16_t x, int16_t y, const uint8_t* data, int16_t w, int16_t h) {
        for (int16_t j = 0; j < h; j++)
            for (int16_t i = 0; i < w; i++) {
                size_t k = (static_cast<size_t>(j) * w + i) * 2;
                this->set_pixel(x + i, y + j, static_cast<uint16_t>((data[k] << 8) | data[k + 1]));
            }
    }

    /**
     * @brief Send only a rectangle of the framebuffer (one window, one Write RAM per row group).
     * @param x,y,w,h Region, clipped to the panel. The rows are sent as consecutive data after the
     *                single `0x5C` command (the first row with the command, the rest as data).
     */
    void show_region(int16_t x, int16_t y, int16_t w, int16_t h) {
        if (!this->_valid) return;
        if (x < 0) { w += x; x = 0; }
        if (y < 0) { h += y; y = 0; }
        if (x + w > this->_width)  w = this->_width - x;
        if (y + h > this->_height) h = this->_height - y;
        if (w <= 0 || h <= 0) return;
        this->_window(static_cast<uint8_t>(x), static_cast<uint8_t>(y),
                      static_cast<uint8_t>(x + w - 1), static_cast<uint8_t>(y + h - 1));
        for (int16_t j = 0; j < h; j++) {
            const uint8_t* row = this->_fb + (static_cast<size_t>(y + j) * this->_width + x) * 2;
            if (j == 0) this->_connection.sendCommand(Base::CMD_WRITE_RAM, row, static_cast<size_t>(w) * 2);
            else        this->_connection.sendData(row, static_cast<size_t>(w) * 2);
        }
    }

    // ---- settings ------------------------------------------------------------------------

    /** @brief Contrast currents of colour channels A, B, C (`0xC1`), 0..255. */
    void set_contrast(uint8_t a, uint8_t b, uint8_t c) {
        const uint8_t p[3] = {a, b, c};
        this->_cmd(Base::CMD_CONTRAST, p, 3);
    }
    /** @brief Master contrast (`0xC7`), n/16 for n = 1..16. */
    void set_master_contrast(uint8_t n) {
        if (n < 1) n = 1;
        if (n > 16) n = 16;
        this->_cmd(Base::CMD_MASTER, static_cast<uint8_t>(n - 1));
    }
    /** @brief Display mode: MODE_OFF (`0xA4`), MODE_ON, MODE_NORMAL (`0xA6`), MODE_INVERSE. */
    void set_display_mode(Mode mode) { this->_cmd(static_cast<uint8_t>(Base::CMD_MODE + (mode & 3))); }
    /** @brief Raw re-map and colour depth byte (`0xA0`). */
    void set_remap(uint8_t value) {
        this->_remap = value;
        this->_cmd(Base::CMD_REMAP, value);
    }
    /** @brief Mirror horizontally (column remap, bit 1) and/or vertically (COM scan reverse, bit 4). */
    void set_flip(bool horizontal, bool vertical) {
        uint8_t r = static_cast<uint8_t>(this->_remap & ~0x12);
        if (horizontal) r |= 0x02;
        if (vertical)   r |= 0x10;
        set_remap(r);
    }
    /** @brief Colour sequence (remap bit 2): true = C -> B -> A (RGB565 words on RGB panels), false = A -> B -> C. */
    void set_color_order(bool bgr) {
        uint8_t r = static_cast<uint8_t>(this->_remap & ~0x04);
        if (bgr) r |= 0x04;
        set_remap(r);
    }
    /** @brief RAM row shown at COM0 (`0xA1`), 0..127: hardware vertical scroll. */
    void set_start_line(uint8_t line) { this->_cmd(Base::CMD_START_LINE, line & 0x7F); }
    /** @brief Vertical shift by COM (`0xA2`), 0..127. */
    void set_display_offset(uint8_t offset) { this->_cmd(Base::CMD_OFFSET, offset & 0x7F); }
    /** @brief Multiplex ratio (`0xCA`), 16..128. */
    void set_multiplex(uint8_t ratio) {
        if (ratio < 16) ratio = 16;
        if (ratio > 128) ratio = 128;
        this->_cmd(Base::CMD_MUX, static_cast<uint8_t>(ratio - 1));
    }
    /** @brief Clock divider code 0..10 (divide by 2^code) and oscillator 0..15 (`0xB3`). */
    void set_clock(uint8_t divide_code, uint8_t osc) {
        this->_cmd(Base::CMD_CLOCK, static_cast<uint8_t>(((osc & 0x0F) << 4) | (divide_code & 0x0F)));
    }
    /** @brief Phase 1 (code 2..15) and phase 2 (code 3..15) lengths (`0xB1`). */
    void set_phase_length(uint8_t phase1, uint8_t phase2) {
        this->_cmd(Base::CMD_PHASE, static_cast<uint8_t>(((phase2 & 0x0F) << 4) | (phase1 & 0x0F)));
    }
    /** @brief Second pre-charge period (`0xB6`), 1..15 DCLK. */
    void set_second_precharge(uint8_t period) { this->_cmd(Base::CMD_PRECHARGE2, period & 0x0F); }
    /** @brief Pre-charge voltage (`0xBB`), 0..31. */
    void set_precharge_voltage(uint8_t value) { this->_cmd(Base::CMD_PRECHARGE_V, value & 0x1F); }
    /** @brief VCOMH voltage (`0xBE`), 0..7. */
    void set_vcomh(uint8_t value) { this->_cmd(Base::CMD_VCOMH, value & 0x07); }
    /**
     * @brief Set the 63-entry gray scale table (`0xB8`).
     * @param settings 63 values 0..180, each more than 1 above the previous one.
     * @return false (and nothing sent) if the table violates the rules.
     */
    bool set_gray_table(const uint8_t* settings) {
        if (settings == nullptr) return false;
        for (int i = 0; i < 63; i++) {
            if (settings[i] > 180) return false;
            if (i > 0 && settings[i] <= settings[i - 1] + 1) return false;
        }
        this->_cmd(Base::CMD_GRAY_TABLE, settings, 63);
        return true;
    }
    /** @brief Restore the built-in linear gray scale table (`0xB9`). */
    void set_gray_linear() { this->_cmd(Base::CMD_GRAY_LINEAR); }
    /** @brief Segment low voltage source (`0xB4`): true = internal, false = external (reset). */
    void set_vsl(bool internal) {
        const uint8_t p[3] = {static_cast<uint8_t>(internal ? 0xA2 : 0xA0), 0xB5, 0x55};
        this->_cmd(Base::CMD_VSL, p, 3);
    }
    /** @brief Internal VDD regulator (`0xAB`): true = enabled (reset), false = external VDD. */
    void set_vdd_regulator(bool internal) { this->_cmd(Base::CMD_FUNCTION, internal ? 1 : 0); }
    /** @brief GPIO0 and GPIO1 modes (`0xB5`), each 0..3. */
    void set_gpio(uint8_t gpio0, uint8_t gpio1) {
        this->_cmd(Base::CMD_GPIO, static_cast<uint8_t>((gpio0 & 3) | ((gpio1 & 3) << 2)));
    }
    /** @brief Command lock (`0xFD`): true = lock (everything but `0xFD` ignored), false = unlock. */
    void set_command_lock(bool lock) { this->_cmd(Base::CMD_LOCK, lock ? 0x16 : 0x12); }

    // ---- scrolling and power -------------------------------------------------------------

    /**
     * @brief Set up horizontal scrolling (`0x96`); start it with scroll_start().
     * @param right     true scrolls toward SEG127, false toward SEG0.
     * @param columns   Columns per step, 1..127.
     * @param start_row First scrolled row.
     * @param rows      Number of scrolled rows (start_row + rows <= 128).
     * @param interval  1 = normal, 2 = slow, 3 = slowest (0 is a test mode).
     */
    void scroll_horizontal(bool right, uint8_t columns, uint8_t start_row, uint8_t rows, uint8_t interval) {
        const uint8_t p[5] = {static_cast<uint8_t>((columns & 0x7F) | (right ? 0 : 0x80)),
                              static_cast<uint8_t>(start_row & 0x7F), rows, 0x00,
                              static_cast<uint8_t>(interval & 3)};
        this->_cmd(Base::CMD_SCROLL_SETUP, p, 5);
    }
    /** @brief Start the scroll configured with scroll_horizontal() (`0x9F`). */
    void scroll_start() { this->_cmd(Base::CMD_SCROLL_START); }
    /** @brief Stop scrolling (`0x9E`) and rewrite the RAM from the framebuffer, as the datasheet requires. */
    void scroll_stop() {
        this->_cmd(Base::CMD_SCROLL_STOP);
        this->show();
    }
    /** @brief Enter sleep (`0xAE`); with @p deep also disable the internal VDD regulator. */
    void sleep(bool deep = false) {
        this->_cmd(Base::CMD_DISPLAY_OFF);
        if (deep) {
            this->_cmd(Base::CMD_FUNCTION, 0);
            this->_deep = true;
        }
    }
    /** @brief Leave sleep: re-enable the regulator if deep-slept (1 ms), display on, wait 200 ms. */
    void wake() {
        if (!this->_valid) return;
        if (this->_deep) {
            this->_cmd(Base::CMD_FUNCTION, 1);
            this->_connection.delay(1);
            this->_deep = false;
        }
        this->_cmd(Base::CMD_DISPLAY_ON);
        this->_connection.delay(200);
    }
    /** @brief Send any command with parameters (parameters with D/C# high). */
    void send_command(uint8_t command, const uint8_t* params = nullptr, size_t len = 0) {
        if (!this->_valid) return;
        this->_connection.sendCommand(command, params, len);
    }
};
