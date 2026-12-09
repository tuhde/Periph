#pragma once
#include <stdint.h>
#include <stddef.h>

/**
 * @brief IL91874 black/white e-paper controller — minimal interface.
 *
 * Drives a 320 x 300 (up to 320 source x 300 gate) black/white
 * electrophoretic panel (Waveshare 2.7inch e-Paper V1 believed, unverified;
 * the IL0373 / IL0398 command family with partial-window commands). The
 * datasheet is the Good Display IL91874 specification v0.3. The driver keeps
 * the picture in a caller-supplied framebuffer and sends it on show(). Every
 * update is the datasheet sequence `DTM1 + DTM2 -> PON -> DRF -> POF`, waiting
 * on BUSY_N after each power/refresh step; show() blocks for the whole refresh
 * (no stated duration; not yet measured).
 *
 * The connection is a display connection (`DisplayConnectionBase` family, see
 * `specs/transport_display.md`) that owns CS#, D/C#, RES# and BUSY_N. The
 * driver is generic over its class (`CONN`): it needs `reset()`,
 * `waitBusy(busyActiveHigh, timeoutMs)`, `sendCommand(cmd, data, len)`,
 * `sendData(data, len)` and, for the Full read methods, `readData(buf, len)`.
 * BUSY_N is active low, so the driver passes `busyActiveHigh = false`.
 *
 * No heap allocation and no exceptions: the framebuffer is an array you
 * provide (`ceil(width / 8) * height` bytes, 12 000 bytes at 320 x 300), and
 * failures are reported through `valid()` and bool return values.
 *
 * Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 = white,
 * bit 0 = black. The controller drives a pixel only when its NEW and OLD bits
 * differ, so the driver sends OLD = NOT NEW: every pixel is driven to its
 * final state and a refresh does not depend on the previous picture. PSR and
 * CDI are written explicitly at initialisation instead of relying on the OTP
 * defaults.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class IL91874Minimal {
public:
    // Colours
    static constexpr uint8_t BLACK = 0;
    static constexpr uint8_t WHITE = 1;
    static constexpr uint8_t RED   = 2;

    // Pixel modes (PSR.BWR)
    static constexpr uint8_t MODE_KW  = 0;
    static constexpr uint8_t MODE_KWR = 1;

    // Commands
    static constexpr uint8_t CMD_PSR   = 0x00;
    static constexpr uint8_t CMD_PWR   = 0x01;
    static constexpr uint8_t CMD_POF   = 0x02;
    static constexpr uint8_t CMD_PFS   = 0x03;
    static constexpr uint8_t CMD_PON   = 0x04;
    static constexpr uint8_t CMD_BTST  = 0x06;
    static constexpr uint8_t CMD_DSLP  = 0x07;
    static constexpr uint8_t CMD_DTM1  = 0x10;
    static constexpr uint8_t CMD_DRF   = 0x12;
    static constexpr uint8_t CMD_DTM2  = 0x13;
    static constexpr uint8_t CMD_PDTM1 = 0x14;
    static constexpr uint8_t CMD_PDTM2 = 0x15;
    static constexpr uint8_t CMD_PDRF  = 0x16;
    static constexpr uint8_t CMD_LUTC  = 0x20;
    static constexpr uint8_t CMD_OSC   = 0x30;
    static constexpr uint8_t CMD_TSC   = 0x40;
    static constexpr uint8_t CMD_TSE   = 0x41;
    static constexpr uint8_t CMD_CDI   = 0x50;
    static constexpr uint8_t CMD_LPD   = 0x51;
    static constexpr uint8_t CMD_TRES  = 0x61;
    static constexpr uint8_t CMD_REV   = 0x70;
    static constexpr uint8_t CMD_FLG   = 0x71;
    static constexpr uint8_t CMD_VV    = 0x81;
    static constexpr uint8_t CMD_VDCS  = 0x82;
    static constexpr uint8_t CMD_ROTP  = 0xA2;

    static constexpr uint16_t MAX_WIDTH  = 320;
    static constexpr uint16_t MAX_HEIGHT = 300;

    /** @brief Bytes one framebuffer plane needs for a panel of @p width x @p height. */
    static constexpr size_t buffer_size(uint16_t width, uint16_t height) {
        return static_cast<size_t>((width + 7) / 8) * height;
    }

    /**
     * @brief Construct the driver and run the initialisation sequence.
     *
     * Hardware reset, wait for BUSY_N, PSR `0x1F` (B/W, LUT from OTP, scan up,
     * shift right, booster on), TRES, and CDI `0x97` (VBD = 10, DDX = 01,
     * 10 hsync so the framebuffer polarity holds). The picture on the panel is
     * left unchanged until show(). The framebuffers are cleared to white.
     *
     * Check valid() afterwards: it is false for a null/invalid buffer or size,
     * an invalid connection, or when BUSY_N never went high.
     *
     * @param connection Display connection (CS#, D/C#, RES#, BUSY_N).
     * @param bw    Framebuffer, `buffer_size(width, height)` bytes.
     * @param red   Red plane buffer of the same size for `MODE_KWR` (Full::set_mode),
     *              or nullptr for a black/white-only driver (KWR is then refused).
     * @param width  Pixels per row, even, 2..320 (default 320).
     * @param height Rows, 1..300 (default 300).
     * @param busy_timeout_ms Limit for every BUSY_N wait, milliseconds
     *              (default 30 000, a driver choice; the refresh has no
     *              stated duration).
     */
    IL91874Minimal(CONN& connection, uint8_t* bw, uint8_t* red = nullptr,
                   uint16_t width = MAX_WIDTH, uint16_t height = MAX_HEIGHT,
                   uint32_t busy_timeout_ms = 30000)
        : _connection(connection), _bw(bw), _red(red), _width(width), _height(height),
          _timeout(busy_timeout_ms), _psr(0x1F), _cdi(0x97), _mode(MODE_KW), _chunk(0), _tse(-1),
          _powered(false), _asleep(false), _valid(true) {
        if (_bw == nullptr || _width < 2 || _width > MAX_WIDTH || (_width & 1) != 0 ||
            _height < 1 || _height > MAX_HEIGHT || !_connection.valid()) {
            _valid = false;
            return;
        }
        clear(WHITE);
        _valid = _init_sequence();
    }

    /** @brief True when construction succeeded and no BUSY_N wait has timed out since. */
    bool valid() const { return _valid; }

    /** @brief Panel width in pixels. */
    uint16_t width() const { return _width; }
    /** @brief Panel height in pixels. */
    uint16_t height() const { return _height; }
    /** @brief True when a red-plane buffer was supplied (needed for MODE_KWR). */
    bool has_red() const { return _red != nullptr; }

    /**
     * @brief Fill the framebuffers with one colour. The panel is unchanged until show().
     * @param color WHITE (default) or BLACK; RED in MODE_KWR (BLACK in MODE_KW).
     */
    void clear(uint8_t color = WHITE) {
        size_t n = buffer_size(_width, _height);
        uint8_t bw  = (color == WHITE) ? 0xFF : 0x00;
        uint8_t red = (color == RED && _mode == MODE_KWR && _red != nullptr) ? 0xFF : 0x00;
        for (size_t i = 0; i < n; i++) _bw[i] = bw;
        if (_red != nullptr) {
            for (size_t i = 0; i < n; i++) _red[i] = red;
        }
    }

    /**
     * @brief Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * @param x     Column, 0 <= x < width().
     * @param y     Row, 0 <= y < height().
     * @param color BLACK (default), WHITE or RED (RED is BLACK in MODE_KW).
     */
    void set_pixel(int16_t x, int16_t y, uint8_t color = BLACK) {
        if (x < 0 || y < 0 || x >= _width || y >= _height) return;
        size_t index = static_cast<size_t>(y) * ((_width + 7) / 8) + (x >> 3);
        uint8_t mask = static_cast<uint8_t>(0x80 >> (x & 7));
        bool white = (color == WHITE);
        bool red   = (color == RED) && _mode == MODE_KWR && _red != nullptr;
        if (white) _bw[index] |= mask; else _bw[index] &= static_cast<uint8_t>(~mask);
        if (_red != nullptr) {
            if (red) _red[index] |= mask; else _red[index] &= static_cast<uint8_t>(~mask);
        }
    }

    /**
     * @brief Write both planes to the controller and run a full display update.
     *
     * `DTM1`, `DTM2`, `PON`, wait BUSY_N, `DRF`, wait BUSY_N, `POF`, wait
     * BUSY_N. Blocks for the whole refresh. If the controller was put to sleep
     * it is woken (hardware reset + initialisation) first.
     *
     * @return false if the driver is invalid or a BUSY_N wait timed out.
     */
    bool show() {
        if (!_valid) return false;
        if (_asleep && !_wake()) return false;
        _write_planes();
        return _power_cycle_refresh();
    }

    /**
     * @brief Put the controller into deep sleep (`POF` if powered, then `DSLP` with check code 0xA5).
     *
     * Only a hardware reset restores communication; show() and Full::wake() do
     * that. The panel keeps its image.
     *
     * @return false if the driver is invalid or the power-off BUSY_N wait timed out.
     */
    bool sleep() {
        if (!_valid) return false;
        if (_powered) {
            _connection.sendCommand(CMD_POF);
            _powered = false;
            if (!_wait_ready()) return false;
        }
        uint8_t code = 0xA5;
        _connection.sendCommand(CMD_DSLP, &code, 1);
        _asleep = true;
        return true;
    }

protected:
    /** @brief Wait for BUSY_N to go high (= ready) within the configured timeout. */
    bool _wait_ready() {
        if (!_connection.waitBusy(false, _timeout)) {
            _valid = false;
            return false;
        }
        return true;
    }

    /** @brief Hardware reset and the initialisation commands. */
    bool _init_sequence() {
        _powered = false;
        _connection.reset();
        if (!_wait_ready()) return false;
        _connection.sendCommand(CMD_PSR, &_psr, 1);
        uint8_t tres[4] = {
            static_cast<uint8_t>((_width >> 8) & 1),
            static_cast<uint8_t>(_width & 0xFE),
            static_cast<uint8_t>((_height >> 8) & 1),
            static_cast<uint8_t>(_height & 0xFF),
        };
        _connection.sendCommand(CMD_TRES, tres, 4);
        _connection.sendCommand(CMD_CDI, &_cdi, 1);   // KW 0x97 / KWR 0xD7: DDX = 01, 10 hsync
        return true;
    }

    /** @brief Exit deep sleep: hardware reset and initialisation. */
    bool _wake() {
        _asleep = false;
        return _init_sequence();
    }

    /**
     * @brief Send one pixel plane as DTM data; a null plane is sent as zeros.
     * @param invert true sends the bitwise complement (OLD = NOT NEW), streamed in 64-byte blocks.
     */
    void _send_plane(uint8_t cmd, const uint8_t* plane, bool invert = false) {
        _connection.sendCommand(cmd);
        size_t total = buffer_size(_width, _height);
        if (plane == nullptr) {
            uint8_t zeros[64] = {0};
            for (size_t off = 0; off < total;) {
                size_t n = (total - off < sizeof(zeros)) ? (total - off) : sizeof(zeros);
                _connection.sendData(zeros, n);
                off += n;
            }
            return;
        }
        if (invert) {
            uint8_t block[64];
            for (size_t off = 0; off < total;) {
                size_t n = (total - off < sizeof(block)) ? (total - off) : sizeof(block);
                for (size_t i = 0; i < n; i++) block[i] = static_cast<uint8_t>(~plane[off + i]);
                _connection.sendData(block, n);
                off += n;
            }
            return;
        }
        size_t chunk = (_chunk == 0) ? total : _chunk;
        for (size_t off = 0; off < total;) {
            size_t n = (total - off < chunk) ? (total - off) : chunk;
            _connection.sendData(plane + off, n);
            off += n;
        }
    }

    /** @brief DTM1 / DTM2 for the whole frame: KW sends OLD = NOT NEW and NEW, KWR the B/W and red planes. */
    void _write_planes() {
        if (_mode == MODE_KW) {
            _send_plane(CMD_DTM1, _bw, true);
            _send_plane(CMD_DTM2, _bw);
        } else {
            _send_plane(CMD_DTM1, _bw);
            _send_plane(CMD_DTM2, _red);
        }
    }

    /** @brief PON, DRF, POF with a BUSY_N wait after each. */
    bool _power_cycle_refresh() {
        if (!_power_on()) return false;
        _connection.sendCommand(CMD_DRF);
        if (!_wait_ready()) return false;
        return _power_off();
    }

    /** @brief PON, wait BUSY_N, then the stored TSE (only active after PON). */
    bool _power_on() {
        _connection.sendCommand(CMD_PON);
        _powered = true;
        if (!_wait_ready()) return false;
        if (_tse >= 0) {
            uint8_t v = static_cast<uint8_t>(_tse);
            _connection.sendCommand(CMD_TSE, &v, 1);
        }
        return true;
    }

    /** @brief POF and wait for BUSY_N. */
    bool _power_off() {
        _connection.sendCommand(CMD_POF);
        _powered = false;
        return _wait_ready();
    }

    CONN&    _connection;
    uint8_t* _bw;
    uint8_t* _red;
    uint16_t _width;
    uint16_t _height;
    uint32_t _timeout;
    uint8_t  _psr;
    uint8_t  _cdi;
    uint8_t  _mode;
    size_t   _chunk;     // pixel-data transfer size in bytes; 0 = whole plane in one transfer
    int16_t  _tse;       // TSE value sent after PON, -1 = not set
    bool     _powered;
    bool     _asleep;
    bool     _valid;
};

/**
 * @brief IL91874 black/white e-paper controller — full interface.
 *
 * Extends IL91874Minimal with drawing helpers, the partial-window update
 * (`PDTM1` / `PDTM2` / `PDRF`), pixel mode / scan direction, power, VCOM and
 * power-off settings, oscillator, user LUTs and the read commands (status, temperature, revision, VCOM, low power, OTP).
 *
 * Register layouts follow the IL91874 datasheet; see
 * `specs/display/il91874.md`. The `read_*` methods need a half-duplex connection wire mode (the controller
 * drives the shared DIN/DOUT line); with a simplex connection they return
 * false.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class IL91874Full : public IL91874Minimal<CONN> {
public:
    typedef IL91874Minimal<CONN> Base;

    IL91874Full(CONN& connection, uint8_t* bw, uint8_t* red = nullptr,
                uint16_t width = Base::MAX_WIDTH, uint16_t height = Base::MAX_HEIGHT,
                uint32_t busy_timeout_ms = 30000)
        : Base(connection, bw, red, width, height, busy_timeout_ms) {}

    // ---- framebuffer ---------------------------------------------------------------------

    /** @brief Colour of one framebuffer pixel: BLACK, WHITE or RED in MODE_KWR (BLACK when out of range). */
    uint8_t get_pixel(int16_t x, int16_t y) const {
        if (x < 0 || y < 0 || x >= this->_width || y >= this->_height) return Base::BLACK;
        size_t index = static_cast<size_t>(y) * ((this->_width + 7) / 8) + (x >> 3);
        uint8_t mask = static_cast<uint8_t>(0x80 >> (x & 7));
        if (this->_mode == Base::MODE_KWR && this->_red != nullptr && (this->_red[index] & mask)) return Base::RED;
        return (this->_bw[index] & mask) ? Base::WHITE : Base::BLACK;
    }

    /** @brief Bresenham line into the framebuffer. */
    void draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1, uint8_t color = Base::BLACK) {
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
    void draw_rect(int16_t x, int16_t y, int16_t w, int16_t h, uint8_t color = Base::BLACK,
                   bool fill = false) {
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
    void blit(int16_t x, int16_t y, const uint8_t* data, int16_t w, int16_t h,
              uint8_t color = Base::BLACK) {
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
     * @brief Update only a window: write just its bytes, then refresh it (`PDRF`).
     *
     * `PON`, `PDTM1` / `PDTM2` with the window's bytes (x and w widened to whole
     * 8-pixel columns), `PDRF` with the window, wait BUSY_N, `POF`. Saves SPI
     * time; the waveform is the OTP waveform (the datasheet defines no partial
     * waveform), so flicker-freeness is unconfirmed.
     *
     * @param data_follow_vcom `DFV_EN` (B/W mode only): pixels whose NEW and OLD bits
     *                         are equal in the window follow the VCOM LUT.
     * @return false if the driver is invalid, the window is empty, or a BUSY_N wait timed out.
     */
    bool show_region(int16_t x, int16_t y, int16_t w, int16_t h, bool data_follow_vcom = false) {
        if (!this->_valid || w <= 0 || h <= 0) return false;
        if (x < 0) { w = static_cast<int16_t>(w + x); x = 0; }
        if (y < 0) { h = static_cast<int16_t>(h + y); y = 0; }
        if (x >= this->_width || y >= this->_height || w <= 0 || h <= 0) return false;
        size_t rowBytes = static_cast<size_t>((this->_width + 7) / 8);
        int16_t x0 = static_cast<int16_t>(x & ~7);
        int16_t x1 = static_cast<int16_t>(((x + w - 1) | 7));
        if (x1 >= static_cast<int16_t>(rowBytes * 8)) x1 = static_cast<int16_t>(rowBytes * 8 - 1);
        int16_t y0 = y;
        int16_t y1 = static_cast<int16_t>(y + h - 1);
        if (y1 >= this->_height) y1 = static_cast<int16_t>(this->_height - 1);
        int16_t ww = static_cast<int16_t>(x1 - x0 + 1);
        int16_t len = static_cast<int16_t>(y1 - y0 + 1);
        if (this->_asleep && !this->_wake()) return false;

        uint8_t win[8] = {
            static_cast<uint8_t>((x0 >> 8) & 1), static_cast<uint8_t>(x0 & 0xF8),
            static_cast<uint8_t>((y0 >> 8) & 1), static_cast<uint8_t>(y0 & 0xFF),
            static_cast<uint8_t>((ww >> 8) & 1), static_cast<uint8_t>(ww & 0xF8),
            static_cast<uint8_t>((len >> 8) & 1), static_cast<uint8_t>(len & 0xFF),
        };
        if (!this->_power_on()) return false;

        size_t winBytes = static_cast<size_t>(ww / 8);
        for (uint8_t plane = 0; plane < 2; plane++) {
            // if/else rather than ?: on the constexpr members: C++11 (AVR) would ODR-use them.
            const uint8_t* buf;
            bool invert = false;
            if (plane == 0) {
                this->_connection.sendCommand(Base::CMD_PDTM1, win, 8);
                if (this->_mode == Base::MODE_KW) { buf = this->_bw; invert = true; }   // OLD = NOT NEW
                else buf = this->_bw;
            } else {
                this->_connection.sendCommand(Base::CMD_PDTM2, win, 8);
                if (this->_mode == Base::MODE_KW) buf = this->_bw;                      // NEW
                else buf = this->_red;
            }
            uint8_t zeros[64] = {0};
            uint8_t block[64];
            for (int16_t row = y0; row <= y1; row++) {
                if (buf == nullptr) {
                    for (size_t off = 0; off < winBytes;) {
                        size_t n = (winBytes - off < sizeof(zeros)) ? (winBytes - off) : sizeof(zeros);
                        this->_connection.sendData(zeros, n);
                        off += n;
                    }
                } else if (invert) {
                    const uint8_t* src = buf + static_cast<size_t>(row) * rowBytes + (x0 >> 3);
                    for (size_t off = 0; off < winBytes;) {
                        size_t n = (winBytes - off < sizeof(block)) ? (winBytes - off) : sizeof(block);
                        for (size_t i = 0; i < n; i++) block[i] = static_cast<uint8_t>(~src[off + i]);
                        this->_connection.sendData(block, n);
                        off += n;
                    }
                } else {
                    this->_connection.sendData(buf + static_cast<size_t>(row) * rowBytes + (x0 >> 3), winBytes);
                }
            }
        }
        if (data_follow_vcom && this->_mode == Base::MODE_KW) win[0] = static_cast<uint8_t>(win[0] | 0x80);
        this->_connection.sendCommand(Base::CMD_PDRF, win, 8);
        if (!this->_wait_ready()) return false;
        return this->_power_off();
    }

    /** @brief Hardware reset and initialisation (exit from deep sleep). The framebuffers are kept. */
    bool wake() {
        if (!this->_valid) return false;
        return this->_wake();
    }

    /** @brief Wait for BUSY_N to go high; @p timeout_ms 0xFFFFFFFF waits without limit. */
    bool wait_busy(uint32_t timeout_ms = 0xFFFFFFFFu) {
        return this->_connection.waitBusy(false, timeout_ms);
    }

    // ---- settings ------------------------------------------------------------------------

    /**
     * @brief Pixel mode (PSR.BWR and the matching CDI value).
     *
     * MODE_KW (default) is black/white with NEW/OLD planes; MODE_KWR is
     * black/white/red, needs a red buffer (has_red()) and KWR waveforms in
     * OTP. The framebuffer is kept.
     *
     * @return false if the driver is invalid or MODE_KWR was requested without a red buffer.
     */
    bool set_mode(uint8_t mode) {
        if (!this->_valid) return false;
        if (mode == Base::MODE_KWR) {
            if (this->_red == nullptr) return false;
            this->_mode = Base::MODE_KWR;
            this->_psr &= static_cast<uint8_t>(~0x10);
            this->_cdi = 0xD7;
        } else {
            this->_mode = Base::MODE_KW;
            this->_psr |= 0x10;
            this->_cdi = 0x97;
        }
        _write_psr();
        this->_connection.sendCommand(Base::CMD_CDI, &this->_cdi, 1);
        return true;
    }

    /** @brief Mirror the picture: horizontal clears SHL, vertical clears UD (framebuffer unchanged). */
    void set_flip(bool horizontal, bool vertical) {
        if (horizontal) this->_psr &= static_cast<uint8_t>(~0x04); else this->_psr |= 0x04;
        if (vertical)   this->_psr &= static_cast<uint8_t>(~0x08); else this->_psr |= 0x08;
        _write_psr();
    }

    /**
     * @brief Source/gate power (`PWR`, internal DC-DC).
     *
     * Advanced: the values must match the panel vendor's, a wrong set can drive the
     * panel outside its rating. The driver does not write PWR by default.
     *
     * @param vsh  Positive source voltage, 2.4 .. 11.0 V (0.2 V steps).
     * @param vsl  Negative source voltage magnitude or value, 2.4 .. 11.0 V.
     * @param vshr Red source voltage, signed, |value| 2.4 .. 11.0 V.
     * @param vgh  Gate voltage magnitude: 16, 15, 14 or 13 V (VGL = -VGH).
     */
    void set_power(float vsh, float vsl, float vshr, float vgh = 16.0f) {
        float l = vsl < 0 ? -vsl : vsl;
        float r = vshr < 0 ? -vshr : vshr;
        int lv = static_cast<int>(16.0f - vgh + 0.5f);
        if (lv < 0) lv = 0;
        if (lv > 3) lv = 3;
        uint8_t p[5] = {
            0x03,                                         // VDS_EN | VDG_EN
            static_cast<uint8_t>(lv),                     // VCOM_HV = 0, VGHL_LV[1:0]
            _code(vsh, 2.4f, 0.2f, 0x2B),
            _code(l, 2.4f, 0.2f, 0x2B),
            static_cast<uint8_t>(_code(r, 2.4f, 0.2f, 0x2B) | (vshr < 0 ? 0x40 : 0x00)),
        };
        this->_connection.sendCommand(Base::CMD_PWR, p, 5);
    }

    /** @brief VCOM_DC (`VDCS`): -0.10 .. -3.00 V in 0.05 V steps. */
    void set_vcom_dc(float volts) {
        uint8_t code = _code(-0.10f - volts, 0.0f, 0.05f, 0x3A);
        this->_connection.sendCommand(Base::CMD_VDCS, &code, 1);
    }

    /**
     * @brief Oscillator / frame rate (`OSC`, 0x30): raw fields.
     *
     * The datasheet maps them to 20 .. 197 Hz (power-on 0x3C = 76.29 Hz); the
     * driver does not convert a frequency.
     *
     * @param sel_div SEL_DIV, 0 .. 3.
     * @param sel_f   SEL_F, 0 .. 63.
     */
    void set_osc(uint8_t sel_div, uint8_t sel_f) {
        uint8_t v = static_cast<uint8_t>(((sel_div & 3) << 6) | (sel_f & 0x3F));
        this->_connection.sendCommand(Base::CMD_OSC, &v, 1);
    }

    /** @brief Booster soft start (`BTST`): phase A, B, C bytes. */
    void set_soft_start(uint8_t a, uint8_t b, uint8_t c) {
        uint8_t p[3] = {a, b, c};
        this->_connection.sendCommand(Base::CMD_BTST, p, 3);
    }

    /**
     * @brief Power-off sequence (`PFS`): VSH, VSL and VSHR off delays.
     * @param vsh_ms  5, 10, 20 or 40 (the nearest value is used).
     * @param vsl_ms  5, 10, 20 or 40.
     * @param vshr_ms 5, 10, 20 or 40.
     */
    void set_power_off_delays(uint8_t vsh_ms, uint8_t vsl_ms, uint8_t vshr_ms) {
        uint8_t v = static_cast<uint8_t>((_delay_code(vsh_ms) << 4) | (_delay_code(vsl_ms) << 2) |
                                         _delay_code(vshr_ms));
        this->_connection.sendCommand(Base::CMD_PFS, &v, 1);
    }

    /**
     * @brief VCOM and data interval (`CDI`).
     *
     * @param cdi      Interval, 0 .. 15 (0b0111 = 10 hsync).
     * @param border   Border data selection VBD, 0 .. 3 (default 2 as in MODE_KW; the
     *                 power-on value in MODE_KWR is 3).
     * @param polarity Data polarity DDX, 0 .. 3 (default 1). The framebuffer mapping
     *                 assumes 1; changing it is the caller's responsibility.
     */
    void set_interval(uint8_t cdi, uint8_t border = 2, uint8_t polarity = 1) {
        uint8_t v = static_cast<uint8_t>(((border & 3) << 6) | ((polarity & 3) << 4) | (cdi & 0x0F));
        this->_cdi = v;
        this->_connection.sendCommand(Base::CMD_CDI, &v, 1);
    }

    /**
     * @brief Temperature sensor source (`TSE`): internal (default) or external LM75, offset -7 .. +7 C.
     *
     * `TSE` is only active after `PON`, so the value is stored and sent right
     * after `PON` inside show() / show_region().
     */
    void set_temperature_sensor(bool external, int8_t offset = 0) {
        if (offset > 7) offset = 7;
        if (offset < -7) offset = -7;
        uint8_t mag = static_cast<uint8_t>(offset < 0 ? -offset : offset);
        this->_tse = static_cast<int16_t>((external ? 0x80 : 0x00) | (offset < 0 ? 0x08 : 0x00) | mag);
    }

    /** @brief Frame-transfer size in bytes for pixel data (0 = whole plane in one transfer, 1 = CS# per byte). */
    void set_data_chunk(size_t bytes) { this->_chunk = bytes; }

    /**
     * @brief Load one user waveform table and select register LUTs (`PSR.REG = 1`).
     *
     * `LUTC` is 44 bytes, the other tables 42 (each checked). Untested: the
     * datasheet gives no example waveform.
     *
     * @param table 0 = VCOM, 1 = W-W, 2 = B-W (R), 3 = W-B (W), 4 = B-B (B) (commands 0x20 .. 0x24).
     * @param data  Table bytes.
     * @param len   Number of bytes.
     * @return false if the driver is invalid, @p table is not 0 .. 4 or @p len is wrong.
     */
    bool write_lut(uint8_t table, const uint8_t* data, size_t len) {
        if (!this->_valid || table > 4 || data == nullptr || len != (table == 0 ? 44u : 42u)) return false;
        this->_connection.sendCommand(static_cast<uint8_t>(Base::CMD_LUTC + table), data, len);
        this->_psr |= 0x20;
        _write_psr();
        return true;
    }

    /** @brief Raw command and parameters (escape hatch). */
    void send_command(uint8_t command, const uint8_t* data = nullptr, size_t len = 0) {
        this->_connection.sendCommand(command, data, len);
    }

    // ---- reads (half-duplex wiring only) --------------------------------------------------

    /** @brief Read `FLG`: 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag, 2 PON, 1 POF, 0 BUSY_N. */
    bool read_status(uint8_t* status) { return _read(Base::CMD_FLG, status, 1); }

    /** @brief Read the internal temperature sensor (`TSC`), signed degrees Celsius; powers on around the read when off. */
    bool read_temperature(int8_t* celsius) {
        if (!this->_valid) return false;
        bool wasOn = this->_powered;
        if (!wasOn) {
            this->_connection.sendCommand(Base::CMD_PON);
            this->_powered = true;
            if (!this->_wait_ready()) return false;
        }
        uint8_t raw[2] = {0, 0};
        bool ok = _read(Base::CMD_TSC, raw, 2);
        if (!wasOn && !this->_power_off()) return false;
        if (!ok) return false;
        *celsius = static_cast<int8_t>(raw[0]);
        return true;
    }

    /** @brief Read `REV`: LUT_REV (one byte). */
    bool read_revision(uint8_t* lut_rev) { return _read(Base::CMD_REV, lut_rev, 1); }

    /** @brief Read the measured VCOM (`VV`): -0.10 V - 0.05 V x VV[5:0]. */
    bool read_vcom(float* volts) {
        uint8_t raw = 0;
        if (!_read(Base::CMD_VV, &raw, 1)) return false;
        *volts = -0.10f - 0.05f * static_cast<float>(raw & 0x3F);
        return true;
    }

    /** @brief Read low-power detection (`LPD`): @p low is true when the supply is low. */
    bool read_low_power(bool* low) {
        uint8_t raw = 0;
        if (!_read(Base::CMD_LPD, &raw, 1)) return false;
        *low = (raw & 1) == 0;
        return true;
    }

    /** @brief Read @p len OTP bytes from address 0 (`ROTP`; the dummy byte is dropped). */
    bool read_otp(uint8_t* buf, size_t len) {
        if (!this->_valid) return false;
        this->_connection.sendCommand(Base::CMD_ROTP);
        uint8_t dummy;
        if (!this->_connection.readData(&dummy, 1)) return false;
        return this->_connection.readData(buf, len);
    }

private:
    void _write_psr() {
        this->_connection.sendCommand(Base::CMD_PSR, &this->_psr, 1);
    }

    bool _read(uint8_t cmd, uint8_t* buf, size_t len) {
        if (!this->_valid) return false;
        this->_connection.sendCommand(cmd);
        return this->_connection.readData(buf, len);
    }

    static uint8_t _delay_code(uint8_t ms) { return ms < 8 ? 0 : ms < 15 ? 1 : ms < 30 ? 2 : 3; }

    static uint8_t _code(float value, float base, float step, uint8_t maxCode) {
        float c = (value - base) / step + 0.5f;
        if (c < 0) return 0;
        if (c > static_cast<float>(maxCode)) return maxCode;
        return static_cast<uint8_t>(c);
    }
};
