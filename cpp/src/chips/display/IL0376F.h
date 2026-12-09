#pragma once
#include <stdint.h>
#include <stddef.h>

/**
 * @brief IL0376F black/white/red e-paper controller — minimal interface.
 *
 * Drives a 200 x 300 (up to 200 source x 300 gate) electrophoretic panel
 * (Waveshare 1.54inch e-Paper (B/C) V1 believed, unverified). The datasheet
 * is the Good Display IL0376F specification (2016-04-07). The chip has no
 * OTP waveform: the eight LUTs (VCOM1, White, Black, Gray1, Gray2, VCOM2,
 * Red0, Red1; 120 bytes) are a required constructor argument and are written
 * after every reset. The driver keeps the picture in caller-supplied
 * framebuffers and sends it on show(). Every update is the sequence
 * `DTM1 + DTM2 -> PON -> DRF -> POF`, waiting on BUSY_N after each
 * power/refresh step; show() blocks for the whole refresh (no stated
 * duration; not yet measured).
 *
 * The connection is a display connection (`DisplayConnectionBase` family, see
 * `specs/transport_display.md`) that owns CS#, D/C#, RES# and BUSY_N. The
 * driver is generic over its class (`CONN`): it needs `reset()`,
 * `waitBusy(busyActiveHigh, timeoutMs)`, `sendCommand(cmd, data, len)`,
 * `sendData(data, len)` and, for the Full read methods, `readData(buf, len)`.
 * BUSY_N is active low, so the driver passes `busyActiveHigh = false`.
 *
 * No heap allocation and no exceptions: the framebuffers are arrays you
 * provide (black/white `bw_buffer_size()` bytes, 2 bits per pixel, 15 000 at
 * 200 x 300; optional red plane `red_buffer_size()` bytes, 1 bit per pixel,
 * 7 500 at 200 x 300) and so is the waveform (kept by pointer, it must outlive
 * the driver). Failures are reported through `valid()` and bool return values.
 *
 * Pixel format: black/white plane `DTM1` with CDI.DDX = 1: 2 bits per pixel,
 * pixel 1 in D7:D6, `00` black, `01` Gray1, `10` Gray2, `11` white; red plane
 * `DTM2`: 1 bit per pixel, 1 = red (assumed). A red pixel is stored as white
 * plus a set red bit. The drive is per pixel value, not NEW/OLD. Nothing here
 * is verified on a panel.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class IL0376FMinimal {
public:
    // Colours
    static constexpr uint8_t BLACK = 0;
    static constexpr uint8_t GRAY1 = 1;
    static constexpr uint8_t GRAY2 = 2;
    static constexpr uint8_t WHITE = 3;
    static constexpr uint8_t RED   = 4;

    // Pixel modes (PSR.KWR)
    static constexpr uint8_t MODE_KW  = 0;
    static constexpr uint8_t MODE_KWR = 1;

    // Commands
    static constexpr uint8_t CMD_PSR   = 0x00;
    static constexpr uint8_t CMD_PWR   = 0x01;
    static constexpr uint8_t CMD_POF   = 0x02;
    static constexpr uint8_t CMD_PON   = 0x04;
    static constexpr uint8_t CMD_BTST  = 0x06;
    static constexpr uint8_t CMD_DTM1  = 0x10;
    static constexpr uint8_t CMD_DRF   = 0x12;
    static constexpr uint8_t CMD_DTM2  = 0x13;
    static constexpr uint8_t CMD_LUT   = 0x20;
    static constexpr uint8_t CMD_PLL   = 0x30;
    static constexpr uint8_t CMD_TSC   = 0x40;
    static constexpr uint8_t CMD_TSE   = 0x41;
    static constexpr uint8_t CMD_CDI   = 0x50;
    static constexpr uint8_t CMD_LPD   = 0x51;
    static constexpr uint8_t CMD_TRES  = 0x61;
    static constexpr uint8_t CMD_REV   = 0x70;
    static constexpr uint8_t CMD_FLG   = 0x71;
    static constexpr uint8_t CMD_VV    = 0x81;
    static constexpr uint8_t CMD_VDCS  = 0x82;

    static constexpr uint16_t MAX_WIDTH  = 200;
    static constexpr uint16_t MAX_HEIGHT = 300;
    /** @brief Waveform size: eight 15-byte LUTs for commands 0x20 .. 0x27. */
    static constexpr size_t WAVEFORM_SIZE = 120;

    /** @brief Bytes the black/white framebuffer (2 bits per pixel) needs for a panel of @p width x @p height. */
    static constexpr size_t bw_buffer_size(uint16_t width, uint16_t height) {
        return static_cast<size_t>((width + 3) / 4) * height;
    }

    /** @brief Bytes the red framebuffer (1 bit per pixel) needs for a panel of @p width x @p height. */
    static constexpr size_t red_buffer_size(uint16_t width, uint16_t height) {
        return static_cast<size_t>((width + 7) / 8) * height;
    }

    /**
     * @brief Construct the driver and run the initialisation sequence.
     *
     * Hardware reset, wait for BUSY_N, PSR `0xDF` (200 x 300, K/W, scan up,
     * shift right, DC-DC on), PWR `0x0F 0x00 0x08 0x08`, TRES, CDI `0x17`, TSE
     * `0x80` and the eight LUTs. The picture on the panel is left unchanged
     * until show(). The framebuffers are cleared to white.
     *
     * Check valid() afterwards: it is false for a null buffer or waveform, an
     * invalid size, an invalid connection, or when BUSY_N never went high.
     *
     * @param connection Display connection (CS#, D/C#, RES#, BUSY_N).
     * @param waveform   Eight 15-byte LUTs (`WAVEFORM_SIZE` bytes) in command order 0x20 .. 0x27.
     * @param bw    Black/white framebuffer, `bw_buffer_size(width, height)` bytes.
     * @param red   Red plane buffer, `red_buffer_size(width, height)` bytes, for `MODE_KWR`
     *              (Full::set_mode), or nullptr for a black/white-only driver (KWR is then refused).
     * @param width  Pixels per row, even, 2..200 (default 200).
     * @param height Rows, 1..300 (default 300).
     * @param busy_timeout_ms Limit for every BUSY_N wait, milliseconds
     *              (default 30 000, a driver choice; the refresh has no
     *              stated duration).
     */
    IL0376FMinimal(CONN& connection, const uint8_t* waveform, uint8_t* bw, uint8_t* red = nullptr,
                   uint16_t width = MAX_WIDTH, uint16_t height = MAX_HEIGHT,
                   uint32_t busy_timeout_ms = 30000)
        : _connection(connection), _waveform(waveform), _bw(bw), _red(red), _width(width),
          _height(height), _timeout(busy_timeout_ms), _psr(0xDF), _cdi(0x17), _tse(0x80),
          _mode(MODE_KW), _ddx(1), _chunk(0), _powered(false), _asleep(false), _valid(true) {
        _pwr[0] = 0x0F; _pwr[1] = 0x00; _pwr[2] = 0x08; _pwr[3] = 0x08;
        if (_bw == nullptr || _waveform == nullptr || _width < 2 || _width > MAX_WIDTH ||
            (_width & 1) != 0 || _height < 1 || _height > MAX_HEIGHT || !_connection.valid()) {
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
     * @param color WHITE (default), GRAY1, GRAY2 or BLACK; RED in MODE_KWR (BLACK in MODE_KW).
     */
    void clear(uint8_t color = WHITE) {
        bool red = (color == RED && _mode == MODE_KWR && _red != nullptr);
        uint8_t level = (color == RED) ? (red ? 3 : 0) : static_cast<uint8_t>(color & 3);
        uint8_t fill = static_cast<uint8_t>(level * 0x55);
        size_t n = bw_buffer_size(_width, _height);
        for (size_t i = 0; i < n; i++) _bw[i] = fill;
        if (_red != nullptr) {
            n = red_buffer_size(_width, _height);
            uint8_t r = red ? 0xFF : 0x00;
            for (size_t i = 0; i < n; i++) _red[i] = r;
        }
    }

    /**
     * @brief Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * @param x     Column, 0 <= x < width().
     * @param y     Row, 0 <= y < height().
     * @param color BLACK (default), GRAY1, GRAY2, WHITE or RED (RED is BLACK in MODE_KW).
     */
    void set_pixel(int16_t x, int16_t y, uint8_t color = BLACK) {
        if (x < 0 || y < 0 || x >= _width || y >= _height) return;
        bool red = (color == RED) && _mode == MODE_KWR && _red != nullptr;
        uint8_t level = (color == RED) ? (red ? 3 : 0) : static_cast<uint8_t>(color & 3);
        size_t index = static_cast<size_t>(y) * ((_width + 3) / 4) + (x >> 2);
        uint8_t shift = static_cast<uint8_t>(6 - 2 * (x & 3));
        _bw[index] = static_cast<uint8_t>((_bw[index] & ~(3 << shift)) | (level << shift));
        if (_red != nullptr) {
            size_t ri = static_cast<size_t>(y) * ((_width + 7) / 8) + (x >> 3);
            uint8_t mask = static_cast<uint8_t>(0x80 >> (x & 7));
            if (red) _red[ri] |= mask; else _red[ri] &= static_cast<uint8_t>(~mask);
        }
    }

    /**
     * @brief Write both planes to the controller and run a full display update.
     *
     * `DTM1`, `DTM2`, `PON`, wait BUSY_N, `DRF`, wait BUSY_N, `POF`, wait
     * BUSY_N. Blocks for the whole refresh. If the controller was powered
     * down with sleep() it is re-initialised (hardware reset, LUTs) first.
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
     * @brief Power the controller off (`POF` if powered). The chip has no deep sleep.
     *
     * The panel keeps its image. wake() or the next show() re-initialises (the
     * LUT registers are lost on a hardware reset).
     *
     * @return false if the driver is invalid or the power-off BUSY_N wait timed out.
     */
    bool sleep() {
        if (!_valid) return false;
        if (_powered && !_power_off()) return false;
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

    /** @brief Hardware reset and the initialisation commands (PSR, PWR, TRES, CDI, TSE, LUTs). */
    bool _init_sequence() {
        _powered = false;
        _connection.reset();
        if (!_wait_ready()) return false;
        _connection.sendCommand(CMD_PSR, &_psr, 1);
        _connection.sendCommand(CMD_PWR, _pwr, 4);
        uint8_t tres[3] = {
            static_cast<uint8_t>(_width & 0xFE),
            static_cast<uint8_t>((_height >> 8) & 1),
            static_cast<uint8_t>(_height & 0xFF),
        };
        _connection.sendCommand(CMD_TRES, tres, 3);
        _connection.sendCommand(CMD_CDI, &_cdi, 1);
        _connection.sendCommand(CMD_TSE, &_tse, 1);
        _write_luts();
        return true;
    }

    /** @brief The eight LUTs, commands 0x20 .. 0x27, 15 bytes each. */
    void _write_luts() {
        for (uint8_t i = 0; i < 8; i++) {
            _connection.sendCommand(static_cast<uint8_t>(CMD_LUT + i), _waveform + 15 * i, 15);
        }
    }

    /** @brief Re-initialise after sleep(): hardware reset and initialisation. */
    bool _wake() {
        _asleep = false;
        return _init_sequence();
    }

    /**
     * @brief Send one plane as DTM data; a null plane is sent as zeros.
     * @param invert true sends the bitwise complement (DDX = 0), streamed in 64-byte blocks.
     */
    void _send_plane(uint8_t cmd, const uint8_t* plane, size_t total, bool invert = false) {
        _connection.sendCommand(cmd);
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

    /** @brief DTM1 (black/white plane, inverted when DDX = 0) and DTM2 (red plane, zeros without one). */
    void _write_planes() {
        _send_plane(CMD_DTM1, _bw, bw_buffer_size(_width, _height), _ddx == 0);
        _send_plane(CMD_DTM2, _red, red_buffer_size(_width, _height));
    }

    /** @brief PON, DRF, POF with a BUSY_N wait after each. */
    bool _power_cycle_refresh() {
        if (!_power_on()) return false;
        _connection.sendCommand(CMD_DRF);
        if (!_wait_ready()) return false;
        return _power_off();
    }

    /** @brief PON and wait for BUSY_N. */
    bool _power_on() {
        _connection.sendCommand(CMD_PON);
        _powered = true;
        return _wait_ready();
    }

    /** @brief POF and wait for BUSY_N. */
    bool _power_off() {
        _connection.sendCommand(CMD_POF);
        _powered = false;
        return _wait_ready();
    }

    CONN&          _connection;
    const uint8_t* _waveform;
    uint8_t*       _bw;
    uint8_t*       _red;
    uint16_t       _width;
    uint16_t       _height;
    uint32_t       _timeout;
    uint8_t        _psr;
    uint8_t        _pwr[4];
    uint8_t        _cdi;
    uint8_t        _tse;
    uint8_t        _mode;
    uint8_t        _ddx;
    size_t         _chunk;     // pixel-data transfer size in bytes; 0 = whole plane in one transfer
    bool           _powered;
    bool           _asleep;
    bool           _valid;
};

/**
 * @brief IL0376F black/white/red e-paper controller — full interface.
 *
 * Extends IL0376FMinimal with drawing helpers, pixel mode / scan direction,
 * power, VCOM, frame rate, soft start, CDI, temperature-sensor source,
 * waveform replacement and the read commands (status, temperature, revision,
 * VCOM, low power). The chip has no partial window, deep sleep, auto
 * sequence or OTP.
 *
 * Register layouts follow the IL0376F datasheet; see
 * `specs/display/il0376f.md`. The `read_*` methods need a half-duplex connection wire mode (the controller
 * drives the shared DIN/DOUT line); with a simplex connection they return
 * false.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class IL0376FFull : public IL0376FMinimal<CONN> {
public:
    typedef IL0376FMinimal<CONN> Base;

    IL0376FFull(CONN& connection, const uint8_t* waveform, uint8_t* bw, uint8_t* red = nullptr,
                uint16_t width = Base::MAX_WIDTH, uint16_t height = Base::MAX_HEIGHT,
                uint32_t busy_timeout_ms = 30000)
        : Base(connection, waveform, bw, red, width, height, busy_timeout_ms) {}

    // ---- framebuffer ---------------------------------------------------------------------

    /** @brief Colour of one framebuffer pixel: BLACK, GRAY1, GRAY2, WHITE or RED (BLACK when out of range). */
    uint8_t get_pixel(int16_t x, int16_t y) const {
        if (x < 0 || y < 0 || x >= this->_width || y >= this->_height) return Base::BLACK;
        if (this->_red != nullptr) {
            size_t ri = static_cast<size_t>(y) * ((this->_width + 7) / 8) + (x >> 3);
            if (this->_red[ri] & (0x80 >> (x & 7))) return Base::RED;
        }
        size_t index = static_cast<size_t>(y) * ((this->_width + 3) / 4) + (x >> 2);
        return static_cast<uint8_t>((this->_bw[index] >> (6 - 2 * (x & 3))) & 3);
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

    /** @brief Hardware reset and initialisation (LUTs rewritten). The framebuffers are kept. */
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
     * @brief Pixel mode (`PSR.KWR`).
     *
     * MODE_KW (default, PSR.KWR = 1) runs LUT1 only; MODE_KWR (PSR.KWR = 0)
     * runs LUT1 and LUT2, makes RED available and needs a red buffer
     * (has_red()). The framebuffer is kept.
     *
     * @return false if the driver is invalid or MODE_KWR was requested without a red buffer.
     */
    bool set_mode(uint8_t mode) {
        if (!this->_valid) return false;
        if (mode == Base::MODE_KWR) {
            if (this->_red == nullptr) return false;
            this->_mode = Base::MODE_KWR;
            this->_psr &= static_cast<uint8_t>(~0x10);
        } else {
            this->_mode = Base::MODE_KW;
            this->_psr |= 0x10;
        }
        _write_psr();
        return true;
    }

    /**
     * @brief Replace the eight LUTs (0x20 .. 0x27) and write them now.
     * @param waveform `WAVEFORM_SIZE` bytes; the pointer is kept and must outlive the driver.
     * @return false if the driver is invalid or @p waveform is null.
     */
    bool set_waveform(const uint8_t* waveform) {
        if (!this->_valid || waveform == nullptr) return false;
        this->_waveform = waveform;
        this->_write_luts();
        return true;
    }

    /** @brief Mirror the picture: horizontal clears SHL, vertical clears UD (framebuffer unchanged). */
    void set_flip(bool horizontal, bool vertical) {
        if (horizontal) this->_psr &= static_cast<uint8_t>(~0x04); else this->_psr |= 0x04;
        if (vertical)   this->_psr &= static_cast<uint8_t>(~0x08); else this->_psr |= 0x08;
        _write_psr();
    }

    /**
     * @brief Power setting (`PWR`, internal DC-DC); kept across wake().
     *
     * Advanced: the values must match the panel vendor's, a wrong set can drive the
     * panel outside its rating.
     *
     * @param rvshls Source supply selection 0 .. 3 (0 = +2.4..8 V / -2.4..-8 V,
     *               1 = +2.4..8 V / -15 V, 2 = +15 V / -2.4..-8 V, 3 = +15 V / -15 V).
     * @param vgh    Gate high level 17 .. 20 V (VGL = -(VGH - 0.7)).
     * @param vdps   Red-LUT positive source, 2.4 .. 8.0 V (0.2 V steps).
     * @param vdns   Red-LUT negative source, -2.4 .. -8.0 V.
     */
    void set_power(uint8_t rvshls, float vgh = 20.0f, float vdps = 4.0f, float vdns = -4.0f) {
        int lv = static_cast<int>(20.0f - vgh + 0.5f);
        if (lv < 0) lv = 0;
        if (lv > 3) lv = 3;
        this->_pwr[0] = static_cast<uint8_t>(((rvshls & 3) << 2) | 0x03);
        this->_pwr[1] = static_cast<uint8_t>(lv);
        this->_pwr[2] = _code(vdps, 2.4f, 0.2f, 0x1C);
        this->_pwr[3] = _code(-vdns, 2.4f, 0.2f, 0x1C);
        this->_connection.sendCommand(Base::CMD_PWR, this->_pwr, 4);
    }

    /** @brief VCOM_DC (`VDCS`): 0 .. -6.3 V in 0.1 V steps. */
    void set_vcom_dc(float volts) {
        uint8_t code = _code(-volts, 0.0f, 0.1f, 0x3F);
        this->_connection.sendCommand(Base::CMD_VDCS, &code, 1);
    }

    /** @brief Frame rate (`PLL`): the nearest rate of the datasheet's M/N table, 3 .. 137 Hz. */
    void set_frame_rate(uint16_t hz) {
        static const uint8_t rates[7][7] = {
            {20, 10, 7, 5, 4, 3, 3},        {39, 20, 13, 10, 8, 7, 6},
            {59, 29, 20, 15, 12, 10, 8},    {78, 39, 26, 20, 16, 13, 11},
            {98, 50, 33, 24, 20, 16, 14},   {117, 59, 39, 29, 23, 20, 17},
            {137, 68, 46, 34, 27, 23, 20},
        };
        uint8_t bm = 5, bn = 2;
        int best = 1000;
        for (uint8_t m = 1; m <= 7; m++) {
            for (uint8_t n = 1; n <= 7; n++) {
                int d = static_cast<int>(rates[m - 1][n - 1]) - static_cast<int>(hz);
                if (d < 0) d = -d;
                if (d < best) { best = d; bm = m; bn = n; }
            }
        }
        uint8_t v = static_cast<uint8_t>((bm << 3) | bn);
        this->_connection.sendCommand(Base::CMD_PLL, &v, 1);
    }

    /** @brief Booster soft start (`BTST`): phase A, B, C bytes. */
    void set_soft_start(uint8_t a, uint8_t b, uint8_t c) {
        uint8_t p[3] = {a, b, c};
        this->_connection.sendCommand(Base::CMD_BTST, p, 3);
    }

    /**
     * @brief VCOM and data interval (`CDI`); kept across wake().
     *
     * @param cdi             Interval, 0 .. 15 (7 = 10 hsync, the power-on value).
     * @param border_floating true floats the border (SD_BDHZ).
     * @param ddx             Data polarity: 1 (default, 00 = black, 11 = white) or 0
     *                        (reversed); with 0 the driver inverts its black/white stream.
     */
    void set_interval(uint8_t cdi, bool border_floating = false, uint8_t ddx = 1) {
        this->_ddx = ddx ? 1 : 0;
        this->_cdi = static_cast<uint8_t>((border_floating ? 0x20 : 0x00) | (this->_ddx << 4) | (cdi & 0x0F));
        this->_connection.sendCommand(Base::CMD_CDI, &this->_cdi, 1);
    }

    /**
     * @brief Temperature sensor source (`TSE`); kept across wake().
     *
     * The chip has no OTP waveform, so the sensor is not needed for updates.
     * The initialisation sends 0x80 (external) as the datasheet's sequences do.
     */
    void set_temperature_sensor(bool external) {
        this->_tse = external ? 0x80 : 0x00;
        this->_connection.sendCommand(Base::CMD_TSE, &this->_tse, 1);
    }

    /** @brief Frame-transfer size in bytes for pixel data (0 = whole plane in one transfer, 1 = CS# per byte). */
    void set_data_chunk(size_t bytes) { this->_chunk = bytes; }

    /** @brief Raw command and parameters (escape hatch). */
    void send_command(uint8_t command, const uint8_t* data = nullptr, size_t len = 0) {
        this->_connection.sendCommand(command, data, len);
    }

    // ---- reads (half-duplex wiring only) --------------------------------------------------

    /** @brief Read `FLG`: 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag, 2 PON, 1 POF, 0 BUSY_N. */
    bool read_status(uint8_t* status) { return _read(Base::CMD_FLG, status, 1); }

    /**
     * @brief Read the temperature sensor (`TSC`); powers on around the read when off.
     *
     * With the external sensor selected (the initialisation default) @p value is
     * the LM75 reading D[10:0] / 8 in whole degrees Celsius; with the internal
     * sensor it is the raw TS[3:0] code (the datasheet layout is unclear).
     */
    bool read_temperature(int8_t* value) {
        if (!this->_valid) return false;
        bool wasOn = this->_powered;
        if (!wasOn && !this->_power_on()) return false;
        uint8_t raw[2] = {0, 0};
        bool ok = _read(Base::CMD_TSC, raw, 2);
        if (!wasOn && !this->_power_off()) return false;
        if (!ok) return false;
        if (this->_tse & 0x80) {
            int16_t v = static_cast<int16_t>(((raw[0] << 8) | raw[1]) >> 5);
            if (v > 1023) v = static_cast<int16_t>(v - 2048);
            *value = static_cast<int8_t>(v >> 3);
        } else {
            *value = static_cast<int8_t>(raw[0] & 0x0F);
        }
        return true;
    }

    /** @brief Read `REV` (one byte). */
    bool read_revision(uint8_t* revision) { return _read(Base::CMD_REV, revision, 1); }

    /** @brief Read the measured VCOM (`VV`): -0.1 V x VV[5:0]. */
    bool read_vcom(float* volts) {
        uint8_t raw = 0;
        if (!_read(Base::CMD_VV, &raw, 1)) return false;
        *volts = -0.1f * static_cast<float>(raw & 0x3F);
        return true;
    }

    /** @brief Read low-power detection (`LPD`): @p low is true when the supply is low. */
    bool read_low_power(bool* low) {
        uint8_t raw = 0;
        if (!_read(Base::CMD_LPD, &raw, 1)) return false;
        *low = (raw & 1) == 0;
        return true;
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

    static uint8_t _code(float value, float base, float step, uint8_t maxCode) {
        float c = (value - base) / step + 0.5f;
        if (c < 0) return 0;
        if (c > static_cast<float>(maxCode)) return maxCode;
        return static_cast<uint8_t>(c);
    }
};
