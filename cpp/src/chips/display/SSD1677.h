#pragma once
#include <stdint.h>
#include <stddef.h>
#include <stdlib.h>

/**
 * @brief SSD1677 black/white/red e-paper controller — minimal interface.
 *
 * Drives an electrophoretic panel of up to 960 source x 680 gate outputs
 * (default 800 x 480). The
 * driver keeps the picture in framebuffers and sends it on show(), which writes
 * both RAM planes and runs a full update (`0x22` + `0x20`) with the OTP
 * waveform. show() blocks for the whole refresh (several seconds, longer
 * for three-colour panels).
 *
 * The connection is a display connection (`DisplayConnectionBase` family, see
 * `specs/transport_display.md`) in simplex wiring that owns CS#, D/C#, RES# and
 * BUSY; RES# and BUSY must be wired and BUSY is active high. Build it with a
 * reset pulse of at least 10 000 µs. The driver is generic over its class
 * (`CONN`): it needs `valid()`, `reset()`, `delay(ms)`,
 * `waitBusy(busyActiveHigh, timeoutMs)`, `sendCommand(cmd, data, len, holdCs)`,
 * `sendData(data, len)`, `beginHold()` and `endHold()`.
 *
 * The framebuffers are allocated on the heap: `width / 8 * height` bytes for
 * the black/white plane (48 000 bytes at 800 x 480) at construction, the same
 * again for the red plane on the first red pixel. No exceptions: a failed
 * allocation makes valid() false (black/white plane) or the drawing call return
 * false (red plane). On boards with 8 KB of RAM or less leave RED unused or use
 * a smaller panel.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class SSD1677Minimal {
public:
    // Colours
    static constexpr uint8_t BLACK = 0;
    static constexpr uint8_t WHITE = 1;
    static constexpr uint8_t RED   = 2;

    // Update modes
    static constexpr uint8_t MODE_COLOR = 0;
    static constexpr uint8_t MODE_BW    = 1;

    // Commands
    static constexpr uint8_t CMD_DRIVER_OUTPUT  = 0x01;
    static constexpr uint8_t CMD_GATE_VOLTAGE   = 0x03;
    static constexpr uint8_t CMD_SOURCE_VOLTAGE = 0x04;
    static constexpr uint8_t CMD_SOFT_START     = 0x0C;
    static constexpr uint8_t CMD_DEEP_SLEEP     = 0x10;
    static constexpr uint8_t CMD_DATA_ENTRY     = 0x11;
    static constexpr uint8_t CMD_SW_RESET       = 0x12;
    static constexpr uint8_t CMD_TEMP_SENSOR    = 0x18;
    static constexpr uint8_t CMD_WRITE_TEMP     = 0x1A;
    static constexpr uint8_t CMD_ACTIVATE       = 0x20;
    static constexpr uint8_t CMD_UPDATE_CTRL2   = 0x22;
    static constexpr uint8_t CMD_RAM_BW         = 0x24;
    static constexpr uint8_t CMD_RAM_RED        = 0x26;
    static constexpr uint8_t CMD_VCOM           = 0x2C;
    static constexpr uint8_t CMD_LUT            = 0x32;
    static constexpr uint8_t CMD_BORDER         = 0x3C;
    static constexpr uint8_t CMD_RAM_X          = 0x44;
    static constexpr uint8_t CMD_RAM_Y          = 0x45;
    static constexpr uint8_t CMD_COUNTER_X      = 0x4E;
    static constexpr uint8_t CMD_COUNTER_Y      = 0x4F;

    static constexpr uint16_t MAX_WIDTH  = 960;
    static constexpr uint16_t MAX_HEIGHT = 680;

    /** @brief Bytes one framebuffer plane needs for a panel of @p width x @p height. */
    static constexpr size_t buffer_size(uint16_t width, uint16_t height) {
        return static_cast<size_t>((width + 7) / 8) * height;
    }

    /**
     * @brief Allocate the framebuffer and run the initialisation sequence.
     *
     * The picture on the panel is left unchanged until show(). Check valid()
     * afterwards: it is false for an invalid size or connection, a failed
     * allocation, or when BUSY never went low.
     *
     * @param connection      Display connection (CS#, D/C#, RES#, BUSY).
     * @param width           Pixels per row, a multiple of 8, 8..960 (default 800).
     * @param height          Rows, 1..680 (default 480).
     * @param busy_timeout_ms Limit for every BUSY wait in milliseconds
     *                        (default 60 000; 0xFFFFFFFF waits without limit).
     */
    explicit SSD1677Minimal(CONN& connection, uint16_t width = 800,
                            uint16_t height = 480, uint32_t busy_timeout_ms = 60000)
        : _connection(connection), _bw(nullptr), _red(nullptr), _width(width), _height(height),
          _timeout(busy_timeout_ms), _mode(0), _gateScan(0), _flipH(false), _flipV(false),
          _userLut(false), _asleep(false), _valid(false) {
        if (_width < 8 || _width > MAX_WIDTH || (_width & 7) != 0 || _height < 1 || _height > MAX_HEIGHT ||
            !_connection.valid()) {
            return;
        }
        _bw = static_cast<uint8_t*>(malloc(buffer_size(_width, _height)));
        if (_bw == nullptr) return;
        _fill(_bw, 0xFF);
        _valid = _init_sequence();
    }

    /** @brief Release the framebuffers. The panel and controller are not touched. */
    ~SSD1677Minimal() {
        free(_bw);
        free(_red);
    }

    SSD1677Minimal(const SSD1677Minimal&) = delete;
    SSD1677Minimal& operator=(const SSD1677Minimal&) = delete;

    /** @brief True when construction succeeded. */
    bool valid() const { return _valid; }

    /** @brief Panel width in pixels. */
    uint16_t width() const { return _width; }
    /** @brief Panel height in pixels. */
    uint16_t height() const { return _height; }

    /**
     * @brief Fill the framebuffers with one colour. The panel is unchanged until show().
     * @param color WHITE (default), BLACK or RED.
     * @return false if the driver is invalid or the red plane could not be allocated.
     */
    bool clear(uint8_t color = 1) {
        if (!_valid) return false;
        if (color == 2 && !_alloc_red()) return false;
        _fill(_bw, color == 1 ? 0xFF : 0x00);
        if (_red != nullptr) _fill(_red, color == 2 ? 0xFF : 0x00);
        return true;
    }

    /**
     * @brief Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *
     * The red plane is allocated on the first RED pixel.
     *
     * @param x     Column, 0 <= x < width().
     * @param y     Row, 0 <= y < height().
     * @param color BLACK (default), WHITE or RED.
     * @return false if the driver is invalid or the red plane could not be allocated.
     */
    bool set_pixel(int16_t x, int16_t y, uint8_t color = 0) {
        if (!_valid) return false;
        if (x < 0 || y < 0 || x >= static_cast<int16_t>(_width) || y >= static_cast<int16_t>(_height))
            return true;
        if (color == 2 && !_alloc_red()) return false;
        size_t index = static_cast<size_t>(y) * (_width / 8) + (x >> 3);
        uint8_t mask = static_cast<uint8_t>(0x80 >> (x & 7));
        if (color == 1) _bw[index] |= mask; else _bw[index] &= static_cast<uint8_t>(~mask);
        if (_red != nullptr) {
            if (color == 2) _red[index] |= mask; else _red[index] &= static_cast<uint8_t>(~mask);
        }
        return true;
    }

    /**
     * @brief Write both planes to the controller RAM and run a full display update.
     *
     * Blocks until BUSY is low again. A sleeping controller is woken (hardware
     * reset + initialisation) first.
     *
     * @return false if the driver is invalid or a BUSY wait timed out.
     */
    bool show() {
        if (!_valid) return false;
        if (_asleep && !_wake()) return false;
        _write_window(0, static_cast<uint8_t>(_width / 8 - 1), 0, static_cast<uint16_t>(_height - 1));
        return _update();
    }

    /**
     * @brief Enter deep sleep (`0x10 0x03`; the controller RAM is lost).
     *
     * Only a hardware reset restores communication; show() and Full::wake() do
     * that. The panel keeps its image; the driver framebuffers are kept.
     *
     * @return false if the driver is invalid.
     */
    bool sleep() { return _deep_sleep(); }

protected:
    void _command(uint8_t command, const uint8_t* data = nullptr, size_t len = 0) {
        _connection.sendCommand(command, data, len, true);
    }
    void _command1(uint8_t command, uint8_t value) { _command(command, &value, 1); }

    bool _wait_ready() { return _connection.waitBusy(true, _timeout); }

    bool _init_sequence() {
        static const uint8_t softStart[5] = {0xAE, 0xC7, 0xC3, 0xC0, 0x40};
        _connection.delay(10);
        _connection.reset();
        if (!_wait_ready()) return false;
        _command(0x12);                       // software reset
        if (!_wait_ready()) return false;
        _connection.delay(10);
        _write_driver_output();
        _write_data_entry();
        _set_window(0, static_cast<uint8_t>(_width / 8 - 1), 0, static_cast<uint16_t>(_height - 1));
        _command1(0x3C, 0x05);                // border follows LUT1 (white)
        _command1(0x18, 0x80);                // internal temperature sensor
        _command(0x0C, softStart, 5);
        _set_counters(0, 0);
        return _wait_ready();
    }

    bool _wake() {
        _asleep = false;
        _userLut = false;                     // the waveform registers do not survive the reset
        return _init_sequence();
    }

    bool _deep_sleep() {
        if (!_valid) return false;
        _command1(0x10, 0x03);                // BUSY stays high until the next hardware reset
        _asleep = true;
        return true;
    }

    void _write_driver_output() {
        uint16_t last = static_cast<uint16_t>(_height - 1);
        uint8_t p[3] = {static_cast<uint8_t>(last & 0xFF), static_cast<uint8_t>(last >> 8), _gateScan};
        _command(0x01, p, 3);
    }

    void _write_data_entry() {
        uint8_t mode = 0x03;                  // X first; Y/X increment, cleared when mirrored
        if (_flipH) mode &= static_cast<uint8_t>(~0x01);
        if (_flipV) mode &= static_cast<uint8_t>(~0x02);
        _command1(0x11, mode);
    }

    // X addresses are pixels: the first pixel of the byte, or the last one when mirrored
    uint16_t _x_start(uint8_t columnByte) const {
        return _flipH ? static_cast<uint16_t>(_width - 1 - 8 * columnByte)
                      : static_cast<uint16_t>(8 * columnByte);
    }
    uint16_t _x_end(uint8_t columnByte) const {
        return _flipH ? static_cast<uint16_t>(_width - 1 - (8 * columnByte + 7))
                      : static_cast<uint16_t>(8 * columnByte + 7);
    }
    uint16_t _ram_y(uint16_t row) const {
        return _flipV ? static_cast<uint16_t>(_height - 1 - row) : row;
    }

    void _set_window(uint8_t bx0, uint8_t bx1, uint16_t y0, uint16_t y1) {
        uint16_t xs = _x_start(bx0), xe = _x_end(bx1);
        uint8_t x[4] = {static_cast<uint8_t>(xs & 0xFF), static_cast<uint8_t>(xs >> 8),
                        static_cast<uint8_t>(xe & 0xFF), static_cast<uint8_t>(xe >> 8)};
        _command(0x44, x, 4);
        uint16_t ys = _ram_y(y0), ye = _ram_y(y1);
        uint8_t y[4] = {static_cast<uint8_t>(ys & 0xFF), static_cast<uint8_t>(ys >> 8),
                        static_cast<uint8_t>(ye & 0xFF), static_cast<uint8_t>(ye >> 8)};
        _command(0x45, y, 4);
    }

    void _set_counters(uint8_t columnByte, uint16_t row) {
        uint16_t rx = _x_start(columnByte);
        uint8_t xc[2] = {static_cast<uint8_t>(rx & 0xFF), static_cast<uint8_t>(rx >> 8)};
        _command(0x4E, xc, 2);
        uint16_t ry = _ram_y(row);
        uint8_t y[2] = {static_cast<uint8_t>(ry & 0xFF), static_cast<uint8_t>(ry >> 8)};
        _command(0x4F, y, 2);
    }

    static uint8_t _reverse_bits(uint8_t v) {
        v = static_cast<uint8_t>(((v & 0xF0) >> 4) | ((v & 0x0F) << 4));
        v = static_cast<uint8_t>(((v & 0xCC) >> 2) | ((v & 0x33) << 2));
        return static_cast<uint8_t>(((v & 0xAA) >> 1) | ((v & 0x55) << 1));
    }

    // One RAM write. A contiguous, unmirrored plane goes out as one transfer;
    // zeros, window rows and mirrored bytes are streamed under one CS# hold.
    void _write_plane(uint8_t command, const uint8_t* plane, uint8_t bx0, uint8_t bx1,
                      uint16_t y0, uint16_t y1) {
        size_t rowBytes = _width / 8;
        size_t count = static_cast<size_t>(bx1 - bx0) + 1;
        size_t rows = static_cast<size_t>(y1 - y0) + 1;
        if (plane != nullptr && !_flipH && count == rowBytes) {
            _command(command, plane + y0 * rowBytes, rows * rowBytes);
            return;
        }
        _connection.beginHold();
        _command(command);
        uint8_t chunk[32];
        size_t used = 0;
        for (size_t row = y0; row <= y1; row++) {
            for (size_t i = 0; i < count; i++) {
                uint8_t value = 0;
                if (plane != nullptr) {
                    value = plane[row * rowBytes + bx0 + i];
                    // X decrement mirrors the byte order only; mirror the 8 pixels here
                    if (_flipH) value = _reverse_bits(value);
                }
                chunk[used++] = value;
                if (used == sizeof(chunk)) {
                    _connection.sendData(chunk, used);
                    used = 0;
                }
            }
        }
        if (used > 0) _connection.sendData(chunk, used);
        _connection.endHold();
    }

    void _write_window(uint8_t bx0, uint8_t bx1, uint16_t y0, uint16_t y1) {
        _set_counters(bx0, y0);
        _write_plane(0x24, _bw, bx0, bx1, y0, y1);
        _set_counters(bx0, y0);
        _write_plane(0x26, _red, bx0, bx1, y0, y1);
    }

    bool _update() {
        // 0xF7 / 0xFF load temperature and OTP waveform; 0xC7 / 0xCF display only
        // and therefore keep a user waveform
        uint8_t sequence;
        if (_userLut) sequence = (_mode == 1) ? 0xCF : 0xC7;
        else          sequence = (_mode == 1) ? 0xFF : 0xF7;
        _command1(0x22, sequence);
        _command(0x20);
        return _wait_ready();
    }

    void _fill(uint8_t* plane, uint8_t value) {
        size_t n = buffer_size(_width, _height);
        for (size_t i = 0; i < n; i++) plane[i] = value;
    }

    bool _alloc_red() {
        if (_red != nullptr) return true;
        _red = static_cast<uint8_t*>(malloc(buffer_size(_width, _height)));
        if (_red == nullptr) return false;
        _fill(_red, 0x00);
        return true;
    }

    CONN&    _connection;
    uint8_t* _bw;
    uint8_t* _red;
    uint16_t _width;
    uint16_t _height;
    uint32_t _timeout;
    uint8_t  _mode;
    uint8_t  _gateScan;
    bool     _flipH;
    bool     _flipV;
    bool     _userLut;
    bool     _asleep;
    bool     _valid;
};

/**
 * @brief SSD1677 black/white/red e-paper controller — full interface.
 *
 * Extends SSD1677Minimal with drawing helpers, RAM-window updates, update mode,
 * mirroring and gate scan order, gate/source/VCOM voltages, border, soft start,
 * temperature sensor, a user waveform and a raw command.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class SSD1677Full : public SSD1677Minimal<CONN> {
public:
    typedef SSD1677Minimal<CONN> Base;

    explicit SSD1677Full(CONN& connection, uint16_t width = 800, uint16_t height = 480,
                         uint32_t busy_timeout_ms = 60000)
        : Base(connection, width, height, busy_timeout_ms) {}

    // ---- framebuffer ---------------------------------------------------------------------

    /** @brief Colour of one framebuffer pixel: BLACK, WHITE or RED (BLACK when out of range). */
    uint8_t get_pixel(int16_t x, int16_t y) const {
        if (!this->_valid || x < 0 || y < 0 || x >= static_cast<int16_t>(this->_width) ||
            y >= static_cast<int16_t>(this->_height)) return 0;
        size_t index = static_cast<size_t>(y) * (this->_width / 8) + (x >> 3);
        uint8_t mask = static_cast<uint8_t>(0x80 >> (x & 7));
        if (this->_red != nullptr && (this->_red[index] & mask)) return 2;
        return (this->_bw[index] & mask) ? 1 : 0;
    }

    /** @brief Bresenham line into the framebuffer. */
    void draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1, uint8_t color = 0) {
        int16_t dx = x1 > x0 ? x1 - x0 : x0 - x1;
        int16_t dy = y1 > y0 ? y0 - y1 : y1 - y0;   // negative |dy|
        int16_t sx = x0 < x1 ? 1 : -1;
        int16_t sy = y0 < y1 ? 1 : -1;
        int16_t err = dx + dy;
        for (;;) {
            this->set_pixel(x0, y0, color);
            if (x0 == x1 && y0 == y1) break;
            int16_t e2 = static_cast<int16_t>(2 * err);
            if (e2 >= dy) { err = static_cast<int16_t>(err + dy); x0 = static_cast<int16_t>(x0 + sx); }
            if (e2 <= dx) { err = static_cast<int16_t>(err + dx); y0 = static_cast<int16_t>(y0 + sy); }
        }
    }

    /** @brief Rectangle outline or filled rectangle into the framebuffer. */
    void draw_rect(int16_t x, int16_t y, int16_t w, int16_t h, uint8_t color = 0, bool fill = false) {
        if (w <= 0 || h <= 0) return;
        if (fill) {
            for (int16_t j = 0; j < h; j++)
                for (int16_t i = 0; i < w; i++) this->set_pixel(x + i, y + j, color);
            return;
        }
        draw_line(x, y, x + w - 1, y, color);
        draw_line(x, y + h - 1, x + w - 1, y + h - 1, color);
        draw_line(x, y, x, y + h - 1, color);
        draw_line(x + w - 1, y, x + w - 1, y + h - 1, color);
    }

    /**
     * @brief Copy a 1-bit-per-pixel bitmap into the framebuffer.
     *
     * Row-major, MSB-first, rows padded to whole bytes. Set bits are drawn in
     * @p color, clear bits leave the framebuffer unchanged.
     */
    void blit(int16_t x, int16_t y, const uint8_t* data, int16_t w, int16_t h, uint8_t color = 0) {
        if (data == nullptr || w <= 0 || h <= 0) return;
        size_t rowBytes = static_cast<size_t>((w + 7) / 8);
        for (int16_t j = 0; j < h; j++) {
            for (int16_t i = 0; i < w; i++) {
                if (data[j * rowBytes + (i >> 3)] & (0x80 >> (i & 7))) this->set_pixel(x + i, y + j, color);
            }
        }
    }

    // ---- updates -------------------------------------------------------------------------

    /**
     * @brief Write only the RAM window covering a region, then run a full update.
     *
     * x and w are widened to whole 8-pixel columns and the region is clipped to
     * the panel. Saves SPI time, not refresh time. The RAM outside the window
     * keeps what was written last, so call show() once first.
     *
     * @return false if the driver is invalid, the region is empty or outside the
     *         panel, or a BUSY wait timed out.
     */
    bool show_region(int16_t x, int16_t y, int16_t w, int16_t h) {
        if (!this->_valid || w <= 0 || h <= 0) return false;
        if (x < 0) { w = static_cast<int16_t>(w + x); x = 0; }
        if (y < 0) { h = static_cast<int16_t>(h + y); y = 0; }
        if (x >= static_cast<int16_t>(this->_width) || y >= static_cast<int16_t>(this->_height) ||
            w <= 0 || h <= 0) return false;
        int32_t xe = static_cast<int32_t>(x) + w - 1;
        int32_t ye = static_cast<int32_t>(y) + h - 1;
        if (xe > this->_width - 1) xe = this->_width - 1;
        if (ye > this->_height - 1) ye = this->_height - 1;
        uint8_t bx0 = static_cast<uint8_t>(x >> 3);
        uint8_t bx1 = static_cast<uint8_t>(xe >> 3);
        uint16_t y0 = static_cast<uint16_t>(y);
        uint16_t y1 = static_cast<uint16_t>(ye);
        if (this->_asleep && !this->_wake()) return false;
        this->_set_window(bx0, bx1, y0, y1);
        this->_write_window(bx0, bx1, y0, y1);
        _full_window();
        return this->_update();
    }

    /**
     * @brief Run the display update again from the current RAM, without writing it.
     *
     * After sleep(false) the RAM content is undefined: use show().
     *
     * @return false if the driver is invalid or a BUSY wait timed out.
     */
    bool refresh() {
        if (!this->_valid) return false;
        if (this->_asleep && !this->_wake()) return false;
        return this->_update();
    }

    /** @brief Waveform kind for subsequent updates: MODE_COLOR (default) or MODE_BW. */
    void set_update_mode(uint8_t mode) { this->_mode = (mode == 1) ? 1 : 0; }

    /**
     * @brief Hardware reset and initialisation (exit from deep sleep).
     *
     * The framebuffers, update mode, flip and gate scan order are kept; other
     * settings return to the initialisation values.
     *
     * @return false if the driver is invalid or a BUSY wait timed out.
     */
    bool wake() {
        if (!this->_valid) return false;
        return this->_wake();
    }

    /**
     * @brief Enter deep sleep (`0x10 0x03`; the controller RAM is lost, the framebuffers are not).
     */
    bool sleep() { return this->_deep_sleep(); }

    /** @brief Wait for BUSY to go low within the constructor's timeout; false on timeout. */
    bool wait_busy() { return this->_wait_ready(); }

    /** @brief Wait for BUSY to go low; @p timeout_ms 0xFFFFFFFF waits without limit. */
    bool wait_busy(uint32_t timeout_ms) { return this->_connection.waitBusy(true, timeout_ms); }

    // ---- settings ------------------------------------------------------------------------

    /** @brief Mirror the picture (framebuffer unchanged); takes effect with the next show(). */
    void set_flip(bool horizontal, bool vertical) {
        if (!this->_valid) return;
        this->_flipH = horizontal;
        this->_flipV = vertical;
        this->_write_data_entry();
        _full_window();
        this->_set_counters(0, 0);
    }

    /** @brief Gate scan order (driver output control B[2:0]): first gate, interlaced; TB is always 0. */
    void set_gate_scan(bool gd, bool sm) {
        if (!this->_valid) return;
        this->_gateScan = static_cast<uint8_t>((gd ? 0x04 : 0) | (sm ? 0x02 : 0));
        this->_write_driver_output();
    }

    /** @brief Gate driving voltage VGH, 12.0 .. 20.0 V in 0.5 V steps (clamped). */
    void set_gate_voltage(float volts) {
        volts = _clamp(volts, 12.0f, 20.0f);
        this->_command1(0x03, static_cast<uint8_t>(0x07 + _nearest((volts - 12.0f) / 0.5f)));
    }

    /**
     * @brief Source driving voltages.
     *
     * @param vsh1 9.0 .. 17.0 V in 0.2 V steps (clamped), >= vsh2.
     * @param vsh2 2.4 .. 17.0 V (0.1 V steps up to 8.8 V, 0.2 V from 9.0 V).
     * @param vsl  -9.0 .. -17.0 V in 0.5 V steps (clamped).
     * @return false (nothing sent) if vsh1 is lower than vsh2.
     */
    bool set_source_voltage(float vsh1, float vsh2, float vsl) {
        if (vsh1 < vsh2) return false;
        vsl = _clamp(vsl, -17.0f, -9.0f);
        uint8_t p[3] = {static_cast<uint8_t>(0x23 + _nearest((_clamp(vsh1, 9.0f, 17.0f) - 9.0f) / 0.2f)),
                        _vsh_code(vsh2),
                        static_cast<uint8_t>(0x1A + 2 * _nearest((-9.0f - vsl) / 0.5f))};
        this->_command(0x04, p, 3);
        return true;
    }

    /** @brief VCOM voltage, -0.2 .. -4.0 V in 0.1 V steps (clamped). */
    void set_vcom(float volts) {
        volts = _clamp(volts, -4.0f, -0.2f);
        this->_command1(0x2C, static_cast<uint8_t>(0x08 + 4 * _nearest((-0.2f - volts) / 0.1f)));
    }

    /** @brief Border waveform control (`0x3C`), raw value. */
    void set_border(uint8_t value) { this->_command1(0x3C, value); }

    /** @brief Booster soft start (`0x0C`, five bytes; `0xAE 0xC7 0xC3 0xC0 0x40` after initialisation). */
    void set_soft_start(uint8_t a, uint8_t b, uint8_t c, uint8_t d, uint8_t e) {
        uint8_t p[5] = {a, b, c, d, e};
        this->_command(0x0C, p, 5);
    }

    /** @brief Temperature sensor: true = on-chip (default), false = external I²C sensor. */
    void set_temperature_sensor(bool internal) { this->_command1(0x18, internal ? 0x80 : 0x48); }

    /** @brief Temperature register, -128.0 .. 127.9375 °C in 1/16 °C steps (clamped). */
    void write_temperature(float celsius) {
        celsius = _clamp(celsius, -128.0f, 127.9375f);
        uint16_t value = static_cast<uint16_t>(
            (static_cast<int>(celsius * 16.0f + 2048.5f) - 2048) & 0x0FFF);
        uint8_t p[2] = {static_cast<uint8_t>(value >> 4), static_cast<uint8_t>((value & 0x0F) << 4)};
        this->_command(0x1A, p, 2);
    }

    /**
     * @brief Load a user waveform.
     *
     * Subsequent updates use the display-only sequence (0xC7 / 0xCF), which keeps
     * the waveform; wake() returns to the OTP waveform.
     *
     * @param lut 105 bytes (waveform setting bytes 0..104), or 110 bytes, where
     *            the last five set VGH, VSH1, VSH2, VSL and VCOM.
     * @param len 105 or 110.
     * @return false (nothing sent) for another length or a null pointer.
     */
    bool write_lut(const uint8_t* lut, size_t len) {
        if (!this->_valid || lut == nullptr || (len != 105 && len != 110)) return false;
        this->_command(0x32, lut, 105);
        if (len == 110) {
            this->_command(0x03, lut + 105, 1);
            this->_command(0x04, lut + 106, 3);
            this->_command(0x2C, lut + 109, 1);
        }
        this->_userLut = true;
        return true;
    }

    /** @brief Raw command and parameters (escape hatch); no BUSY wait. */
    void send_command(uint8_t command, const uint8_t* data = nullptr, size_t len = 0) {
        this->_command(command, data, len);
    }

private:
    void _full_window() {
        this->_set_window(0, static_cast<uint8_t>(this->_width / 8 - 1), 0,
                          static_cast<uint16_t>(this->_height - 1));
    }

    static float _clamp(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }
    static int _nearest(float v) { return static_cast<int>(v + 0.5f); }   // v >= 0

    static uint8_t _vsh_code(float volts) {
        volts = _clamp(volts, 2.4f, 17.0f);
        if (volts < 8.9f) return static_cast<uint8_t>(0x8E + _nearest(((volts < 8.8f ? volts : 8.8f) - 2.4f) / 0.1f));
        return static_cast<uint8_t>(0x23 + _nearest(((volts > 9.0f ? volts : 9.0f) - 9.0f) / 0.2f));
    }
};
