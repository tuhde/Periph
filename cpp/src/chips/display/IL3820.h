#pragma once
#include <stdint.h>
#include <stddef.h>
#include <stdlib.h>

/**
 * @brief IL3820 black/white e-paper controller — minimal interface.
 *
 * Drives an electrophoretic panel of up to 240 source x 320 gate outputs. The
 * driver keeps the picture in a framebuffer and sends it on show(), which
 * writes the RAM, loads the OTP waveform for 25 °C (the chip has no temperature
 * sensor of its own) and runs a full display update. show() blocks for the
 * whole refresh (several seconds). If the module's OTP holds no usable
 * waveform, use IL3820Full::write_lut() with the vendor waveform.
 *
 * The connection is a display connection (`DisplayConnectionBase` family, see
 * `specs/transport_display.md`) in simplex wiring that owns CS#, D/C#, RES# and
 * BUSY; RES# and BUSY must be wired and BUSY is active high. The SPI clock must
 * not exceed 4 MHz. Build it with a reset pulse of at least 10 000 µs. The
 * driver is generic over its class (`CONN`): it needs `valid()`, `reset()`,
 * `delay(ms)`, `waitBusy(busyActiveHigh, timeoutMs)`,
 * `sendCommand(cmd, data, len, holdCs)`, `sendData(data, len)`, `beginHold()`
 * and `endHold()`.
 *
 * The framebuffer is allocated on the heap: `ceil(width / 8) * height` bytes
 * (4 736 at 128 x 296, 9 600 at 240 x 320) at construction. No exceptions: a
 * failed allocation makes valid() false. On boards with 8 KB of RAM or less use
 * a smaller panel.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class IL3820Minimal {
public:
    // Colours
    static constexpr uint8_t BLACK = 0;
    static constexpr uint8_t WHITE = 1;

    // Commands
    static constexpr uint8_t CMD_DRIVER_OUTPUT  = 0x01;
    static constexpr uint8_t CMD_GATE_VOLTAGE   = 0x03;
    static constexpr uint8_t CMD_SOURCE_VOLTAGE = 0x04;
    static constexpr uint8_t CMD_NON_OVERLAP    = 0x0B;
    static constexpr uint8_t CMD_SOFT_START     = 0x0C;
    static constexpr uint8_t CMD_GATE_START     = 0x0F;
    static constexpr uint8_t CMD_DEEP_SLEEP     = 0x10;
    static constexpr uint8_t CMD_DATA_ENTRY     = 0x11;
    static constexpr uint8_t CMD_WRITE_TEMP     = 0x1A;
    static constexpr uint8_t CMD_LOAD_TEMP      = 0x1D;
    static constexpr uint8_t CMD_ACTIVATE       = 0x20;
    static constexpr uint8_t CMD_UPDATE_CTRL1   = 0x21;
    static constexpr uint8_t CMD_UPDATE_CTRL2   = 0x22;
    static constexpr uint8_t CMD_RAM            = 0x24;
    static constexpr uint8_t CMD_VCOM           = 0x2C;
    static constexpr uint8_t CMD_LUT            = 0x32;
    static constexpr uint8_t CMD_DUMMY_LINE     = 0x3A;
    static constexpr uint8_t CMD_GATE_WIDTH     = 0x3B;
    static constexpr uint8_t CMD_BORDER         = 0x3C;
    static constexpr uint8_t CMD_RAM_X          = 0x44;
    static constexpr uint8_t CMD_RAM_Y          = 0x45;
    static constexpr uint8_t CMD_COUNTER_X      = 0x4E;
    static constexpr uint8_t CMD_COUNTER_Y      = 0x4F;

    static constexpr uint16_t MAX_WIDTH  = 240;
    static constexpr uint16_t MAX_HEIGHT = 320;

    /** @brief Bytes the framebuffer needs for a panel of @p width x @p height. */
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
     * @param width           Pixels per row, 1..240 (default 240); the row stride is ceil(width / 8).
     * @param height          Rows, 16..320 (default 320).
     * @param busy_timeout_ms Limit for every BUSY wait in milliseconds
     *                        (default 30 000; 0xFFFFFFFF waits without limit).
     */
    explicit IL3820Minimal(CONN& connection, uint16_t width = MAX_WIDTH,
                            uint16_t height = MAX_HEIGHT, uint32_t busy_timeout_ms = 30000)
        : _connection(connection), _fb(nullptr), _width(width), _height(height),
          _timeout(busy_timeout_ms), _lut(nullptr), _rowBytes(0), _gateStart(0),
          _temperature(25.0f), _ctrl1(0), _gateScan(0), _flipH(false), _flipV(false),
          _external(false), _initialDisplay(true), _ctrl1Set(false), _asleep(false), _valid(false) {
        if (_width < 1 || _width > MAX_WIDTH || _height < 16 || _height > MAX_HEIGHT ||
            !_connection.valid()) {
            return;
        }
        _rowBytes = static_cast<uint16_t>((_width + 7) / 8);
        _fb = static_cast<uint8_t*>(malloc(buffer_size(_width, _height)));
        if (_fb == nullptr) return;
        _fill(_fb, 0xFF);
        _valid = _init_sequence();
    }

    /** @brief Release the framebuffer. The panel and controller are not touched. */
    ~IL3820Minimal() {
        free(_fb);
        free(_lut);
    }

    IL3820Minimal(const IL3820Minimal&) = delete;
    IL3820Minimal& operator=(const IL3820Minimal&) = delete;

    /** @brief True when construction succeeded. */
    bool valid() const { return _valid; }

    /** @brief Panel width in pixels. */
    uint16_t width() const { return _width; }
    /** @brief Panel height in pixels. */
    uint16_t height() const { return _height; }

    /**
     * @brief Fill the framebuffer with one colour. The panel is unchanged until show().
     * @param color WHITE (default) or BLACK.
     * @return false if the driver is invalid.
     */
    bool clear(uint8_t color = 1) {
        if (!_valid) return false;
        _fill(_fb, color == 1 ? 0xFF : 0x00);
        return true;
    }

    /**
     * @brief Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     *
     * @param x     Column, 0 <= x < width().
     * @param y     Row, 0 <= y < height().
     * @param color BLACK (default) or WHITE.
     * @return false if the driver is invalid.
     */
    bool set_pixel(int16_t x, int16_t y, uint8_t color = 0) {
        if (!_valid) return false;
        if (x < 0 || y < 0 || x >= static_cast<int16_t>(_width) || y >= static_cast<int16_t>(_height))
            return true;
        size_t index = static_cast<size_t>(y) * _rowBytes + (x >> 3);
        uint8_t mask = static_cast<uint8_t>(0x80 >> (x & 7));
        if (color == 1) _fb[index] |= mask; else _fb[index] &= static_cast<uint8_t>(~mask);
        return true;
    }

    /**
     * @brief Write the framebuffer to the controller RAM and run a full display update.
     *
     * Blocks until BUSY is low again. A sleeping controller is woken (hardware
     * reset + initialisation) first.
     *
     * @return false if the driver is invalid or a BUSY wait timed out.
     */
    bool show() {
        if (!_valid) return false;
        if (_asleep && !_wake()) return false;
        _write_window(0, static_cast<uint8_t>(_rowBytes - 1), 0, static_cast<uint16_t>(_height - 1));
        return _update();
    }

    /**
     * @brief Enter deep sleep (the RAM is not retained).
     *
     * Only a hardware reset restores communication; show() and Full::wake() do
     * that. The panel keeps its image.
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
        _connection.delay(10);
        _connection.reset();
        if (!_wait_ready()) return false;
        _write_driver_output();
        _command1(CMD_GATE_VOLTAGE, 0xEA);    // VGH 22 V, VGL -20 V (power-on values)
        _command1(CMD_SOURCE_VOLTAGE, 0x0A);  // VSH = -VSL = 15 V
        _command1(CMD_DUMMY_LINE, 0x02);
        _command1(CMD_GATE_WIDTH, 0x08);
        _command1(CMD_BORDER, 0x33);          // border stays in the white state (GS1 -> GS1)
        _write_data_entry();
        _set_window(0, static_cast<uint8_t>(_rowBytes - 1), 0, static_cast<uint16_t>(_height - 1));
        _set_counters(0, 0);
        if (_ctrl1Set) _command1(CMD_UPDATE_CTRL1, _ctrl1);
        if (_lut != nullptr) _command(CMD_LUT, _lut, 30);
        return true;
    }

    bool _wake() {
        _asleep = false;
        return _init_sequence();              // re-sends a user waveform: the registers do not survive the reset
    }

    bool _deep_sleep() {
        if (!_valid) return false;
        _command1(CMD_DEEP_SLEEP, 0x01);      // BUSY stays high until the next hardware reset
        _asleep = true;
        return true;
    }

    void _write_driver_output() {
        uint16_t last = static_cast<uint16_t>(_height - 1);
        uint8_t p[3] = {static_cast<uint8_t>(last & 0xFF), static_cast<uint8_t>(last >> 8), _gateScan};
        _command(0x01, p, 3);
        if (_gateStart != 0) {
            uint8_t q[2] = {static_cast<uint8_t>(_gateStart & 0xFF), static_cast<uint8_t>(_gateStart >> 8)};
            _command(CMD_GATE_START, q, 2);
        }
    }

    void _write_data_entry() {
        uint8_t mode = 0x03;                  // X first; Y/X increment, cleared when mirrored
        if (_flipH) mode &= static_cast<uint8_t>(~0x01);
        if (_flipV) mode &= static_cast<uint8_t>(~0x02);
        _command1(0x11, mode);
    }

    uint8_t _ram_x(uint8_t columnByte) const {
        return _flipH ? static_cast<uint8_t>(_rowBytes - 1 - columnByte) : columnByte;
    }
    uint16_t _ram_y(uint16_t row) const {
        return _flipV ? static_cast<uint16_t>(_height - 1 - row) : row;
    }

    void _set_window(uint8_t bx0, uint8_t bx1, uint16_t y0, uint16_t y1) {
        uint8_t x[2] = {_ram_x(bx0), _ram_x(bx1)};
        _command(0x44, x, 2);
        uint16_t ys = _ram_y(y0), ye = _ram_y(y1);
        uint8_t y[4] = {static_cast<uint8_t>(ys & 0xFF), static_cast<uint8_t>(ys >> 8),
                        static_cast<uint8_t>(ye & 0xFF), static_cast<uint8_t>(ye >> 8)};
        _command(0x45, y, 4);
    }

    void _set_counters(uint8_t columnByte, uint16_t row) {
        _command1(0x4E, _ram_x(columnByte));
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
        size_t rowBytes = _rowBytes;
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
        _write_plane(CMD_RAM, _fb, bx0, bx1, y0, y1);
    }

    bool _run(uint8_t stages) {
        _command1(CMD_UPDATE_CTRL2, stages);
        _command(CMD_ACTIVATE);
        return _wait_ready();
    }

    bool _update() {
        if (_lut == nullptr) {
            // 0xFF: clock, charge pump, load temperature, load LUT, initial display, pattern
            // display, charge pump off, clock off; 0xF7 skips the initial display
            if (_external) {
                _command(CMD_LOAD_TEMP);
                if (!_wait_ready()) return false;
            } else {
                int v = (static_cast<int>(_temperature * 16.0f + 2048.5f) - 2048) & 0x0FFF;
                uint8_t t[2] = {static_cast<uint8_t>(v >> 4), static_cast<uint8_t>((v & 0x0F) << 4)};
                _command(CMD_WRITE_TEMP, t, 2);
            }
            if (!_run(_initialDisplay ? 0xFF : 0xF7)) return false;
        } else {
            if (!_run(0xC0)) return false;
            if (!_run(_initialDisplay ? 0x0C : 0x04)) return false;
            if (!_run(0x03)) return false;
        }
        // history buffer sync (assumed, see the spec): write the frame a second time
        _write_window(0, static_cast<uint8_t>(_rowBytes - 1), 0, static_cast<uint16_t>(_height - 1));
        return true;
    }

    void _fill(uint8_t* plane, uint8_t value) {
        size_t n = buffer_size(_width, _height);
        for (size_t i = 0; i < n; i++) plane[i] = value;
    }

    CONN&    _connection;
    uint8_t* _fb;
    uint16_t _width;
    uint16_t _height;
    uint32_t _timeout;
    uint8_t* _lut;
    uint16_t _rowBytes;
    uint16_t _gateStart;
    float    _temperature;
    uint8_t  _ctrl1;
    uint8_t  _gateScan;
    bool     _flipH;
    bool     _flipV;
    bool     _external;
    bool     _initialDisplay;
    bool     _ctrl1Set;
    bool     _asleep;
    bool     _valid;
};

/**
 * @brief IL3820 black/white e-paper controller — full interface.
 *
 * Extends IL3820Minimal with drawing helpers, RAM-window updates, temperature
 * (host value or external I²C sensor), the initial display stage, mirroring and
 * gate scan order, gate/source/VCOM voltages, frame timing, non-overlap,
 * border, soft start, a user waveform and a raw command.
 *
 * @tparam CONN Display connection class.
 */
template <typename CONN>
class IL3820Full : public IL3820Minimal<CONN> {
public:
    typedef IL3820Minimal<CONN> Base;

    explicit IL3820Full(CONN& connection, uint16_t width = 240, uint16_t height = 320,
                         uint32_t busy_timeout_ms = 30000)
        : Base(connection, width, height, busy_timeout_ms) {}

    // ---- framebuffer ---------------------------------------------------------------------

    /** @brief Colour of one framebuffer pixel: BLACK or WHITE (BLACK when out of range). */
    uint8_t get_pixel(int16_t x, int16_t y) const {
        if (!this->_valid || x < 0 || y < 0 || x >= static_cast<int16_t>(this->_width) ||
            y >= static_cast<int16_t>(this->_height)) return 0;
        size_t index = static_cast<size_t>(y) * this->_rowBytes + (x >> 3);
        uint8_t mask = static_cast<uint8_t>(0x80 >> (x & 7));
        return (this->_fb[index] & mask) ? 1 : 0;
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
     * @brief Run the display update again from the current RAM.
     *
     * The RAM is not rewritten for the update itself (the history buffer is
     * synchronised afterwards, as in show()). After sleep() the RAM content is
     * undefined: use show().
     *
     * @return false if the driver is invalid or a BUSY wait timed out.
     */
    bool refresh() {
        if (!this->_valid) return false;
        if (this->_asleep && !this->_wake()) return false;
        return this->_update();
    }

    /**
     * @brief Temperature that selects the OTP waveform, -128.0 .. 127.9375 °C (clamped, default 25.0).
     *
     * The chip has no temperature sensor: the value is written to the
     * temperature register (`0x1A`) before every OTP-waveform update. Nothing
     * is sent now.
     */
    void set_temperature(float celsius) { this->_temperature = _clamp(celsius, -128.0f, 127.9375f); }

    /**
     * @brief Load the temperature from an I²C sensor on TSCL/TSDA.
     * @param enabled true sends `0x1D` (load the temperature register from the sensor)
     *                instead of writing the temperature register.
     */
    void use_external_sensor(bool enabled) { this->_external = enabled; }

    /**
     * @brief Include (default) or skip the initial display stage of the update.
     *
     * The stage drives every pixel to a fixed grey state first (a full-screen
     * flash on most panels). Skipping it gives a faster, differential update and
     * needs a correct history buffer (never after deep sleep or a power cycle).
     */
    void set_initial_display(bool enabled) { this->_initialDisplay = enabled; }

    /**
     * @brief Display update control 1 (`0x21`): initial update option and OLD-RAM bypass.
     * @param option       Initial update option 0..3 (A[1:0]; 1 = GS0 -> GS1 is the power-on value).
     * @param bypass       true replaces the history buffer with a constant (A[7]).
     * @param bypass_value The constant, 0 or 1 (A[4]).
     */
    void set_initial_update(uint8_t option, bool bypass = false, uint8_t bypass_value = 0) {
        if (!this->_valid) return;
        this->_ctrl1 = static_cast<uint8_t>((bypass ? 0x80 : 0) | ((bypass_value & 1) ? 0x10 : 0) | (option & 0x03));
        this->_ctrl1Set = true;
        this->_command1(Base::CMD_UPDATE_CTRL1, this->_ctrl1);
    }

    /**
     * @brief Hardware reset and initialisation (exit from deep sleep).
     *
     * The framebuffer, temperature, flip, gate scan, initial update control and a
     * user waveform are kept (the waveform is sent again); other settings return
     * to the initialisation values. The RAM is undefined afterwards: the next
     * show() rewrites it.
     *
     * @return false if the driver is invalid or a BUSY wait timed out.
     */
    bool wake() {
        if (!this->_valid) return false;
        return this->_wake();
    }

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

    /**
     * @brief Gate scan order (driver output control B[2:0]) and first scanned gate (`0x0F`).
     * @param start First scanned gate line, default 0.
     */
    void set_gate_scan(bool gd, bool sm, bool tb, uint16_t start = 0) {
        if (!this->_valid) return;
        this->_gateScan = static_cast<uint8_t>((gd ? 0x04 : 0) | (sm ? 0x02 : 0) | (tb ? 0x01 : 0));
        this->_gateStart = start < this->_height ? start : static_cast<uint16_t>(this->_height - 1);
        this->_write_driver_output();
        if (this->_gateStart == 0) {
            uint8_t z[2] = {0, 0};
            this->_command(Base::CMD_GATE_START, z, 2);
        }
    }

    /** @brief Gate driving voltages: VGH 15.0 .. 22.0 V, VGL -15.0 .. -20.0 V in 0.5 V steps (`0x03`, clamped). */
    void set_gate_voltage(float vgh, float vgl) {
        vgh = _clamp(vgh, 15.0f, 22.0f);
        vgl = _clamp(vgl, -20.0f, -15.0f);
        this->_command1(0x03, static_cast<uint8_t>((_nearest((vgh - 15.0f) / 0.5f) << 4) |
                                                   _nearest((-vgl - 15.0f) / 0.5f)));
    }

    /** @brief Source driving voltage VSH = -VSL, 10.0 .. 17.0 V in 0.5 V steps (`0x04`, clamped). */
    void set_source_voltage(float volts) {
        volts = _clamp(volts, 10.0f, 17.0f);
        this->_command1(0x04, static_cast<uint8_t>(_nearest((volts - 10.0f) / 0.5f)));
    }

    /** @brief VCOM register (`0x2C`), raw value; the datasheet gives no code table. */
    void set_vcom(uint8_t code) { this->_command1(0x2C, code); }

    /**
     * @brief Frame rate: dummy line period (`0x3A`, 0..127, default 2) and gate line width
     *        (`0x3B`, 0..15, default 8 = 62 µs).
     */
    void set_frame_timing(uint8_t dummy_lines, uint8_t gate_width) {
        this->_command1(0x3A, static_cast<uint8_t>(dummy_lines & 0x7F));
        this->_command1(0x3B, static_cast<uint8_t>(gate_width & 0x0F));
    }

    /** @brief Gate/source non-overlap period (`0x0B`): even 4..28 oscillator clocks (clamped, default 10). */
    void set_non_overlap(uint8_t clocks) {
        if (clocks < 4) clocks = 4;
        if (clocks > 28) clocks = 28;
        this->_command1(0x0B, static_cast<uint8_t>(clocks / 2));
    }

    /** @brief Border waveform control (`0x3C`), raw value. */
    void set_border(uint8_t value) { this->_command1(0x3C, value); }

    /** @brief Booster soft start (`0x0C`): phase 1, 2 and 3 bytes (bit 7 = 1 in each). */
    void set_soft_start(uint8_t a, uint8_t b, uint8_t c) {
        uint8_t p[3] = {a, b, c};
        this->_command(0x0C, p, 3);
    }

    /**
     * @brief Load a user waveform.
     *
     * Subsequent updates skip the temperature and LUT load stages and run the
     * clock / charge-pump / display sequence only; use_otp_waveform() returns to
     * the OTP waveform. The waveform is copied and sent again after wake().
     *
     * @param lut 30 bytes (waveform setting bytes 0..29, command `0x32`): 20
     *            voltage-select bytes followed by 10 phase-length bytes.
     * @param len Must be 30.
     * @return false (nothing sent) for another length, a null pointer or a failed copy.
     */
    bool write_lut(const uint8_t* lut, size_t len) {
        if (!this->_valid || lut == nullptr || len != 30) return false;
        uint8_t* copy = static_cast<uint8_t*>(malloc(len));
        if (copy == nullptr) return false;
        for (size_t i = 0; i < len; i++) copy[i] = lut[i];
        free(this->_lut);
        this->_lut = copy;
        this->_command(Base::CMD_LUT, copy, len);
        return true;
    }

    /** @brief Return to the OTP waveform selected by the temperature. */
    void use_otp_waveform() {
        free(this->_lut);
        this->_lut = nullptr;
    }

    /** @brief Raw command and parameters (escape hatch); no BUSY wait. */
    void send_command(uint8_t command, const uint8_t* data = nullptr, size_t len = 0) {
        this->_command(command, data, len);
    }

private:
    void _full_window() {
        this->_set_window(0, static_cast<uint8_t>(this->_rowBytes - 1), 0,
                          static_cast<uint16_t>(this->_height - 1));
    }

    static float _clamp(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }
    static int _nearest(float v) { return static_cast<int>(v + 0.5f); }   // v >= 0
};
