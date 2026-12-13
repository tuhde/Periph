#pragma once
#include <stdint.h>
#include <stddef.h>
#include "InputPin.h"
#include "OutputPin.h"

/** @brief How the display controller's data pin is wired to the host.
 *
 *  - kSimplex:       MOSI -> DIN, write only; readData() is not available.
 *  - kHalfDuplexHW:  DIN/DOUT shared with MOSI, read through the host SPI
 *                    peripheral's hardware 3-wire (half-duplex) mode; only on
 *                    platforms that have one.
 *  - kHalfDuplexPin: MOSI -- resistor -- MISO joined at DIN/DOUT, read through
 *                    a full-duplex (hardware or software) SPI master that
 *                    samples MISO.
 */
enum class DisplayWireMode : uint8_t {
    kSimplex = 0,
    kHalfDuplexHW = 1,
    kHalfDuplexPin = 2,
};

/** @brief Wire format of the pixels sent by sendPixels() / sendFill(); it must match COLMOD.
 *
 *  - kRGB565: 2 bytes per pixel, big-endian.
 *  - kRGB666: 3 bytes per pixel, R, G, B with the 6 bits in the upper bits of each byte.
 */
enum class PixelFormat : uint8_t {
    kRGB565 = 0,
    kRGB666 = 1,
};

/** @brief Scratch buffer used for pixel conversion and fill, in bytes (a multiple of 2 and 3). */
#if defined(__AVR__)
static constexpr size_t kDisplayScratchBytes = 96;
#else
static constexpr size_t kDisplayScratchBytes = 480;
#endif

/** @brief Wire bytes per pixel of @p fmt. */
inline size_t displayBytesPerPixel(PixelFormat fmt) {
    return fmt == PixelFormat::kRGB666 ? 3 : 2;
}

/** @brief Store the wire bytes of the RGB565 value @p v at @p out and return their number. */
inline size_t displayPutPixel(uint8_t* out, uint16_t v, PixelFormat fmt) {
    if (fmt == PixelFormat::kRGB666) {
        out[0] = static_cast<uint8_t>(((v >> 8) & 0xF8) | ((v >> 13) & 0x04));
        out[1] = static_cast<uint8_t>((v >> 3) & 0xFC);
        out[2] = static_cast<uint8_t>(((v << 3) & 0xF8) | ((v >> 2) & 0x04));
        return 3;
    }
    out[0] = static_cast<uint8_t>(v >> 8);
    out[1] = static_cast<uint8_t>(v & 0xFF);
    return 2;
}

/** @brief Convert @p count pixels to wire bytes and hand them to @p sink in scratch-sized pieces.
 *
 *  @param count Number of pixels.
 *  @param fmt   Wire format.
 *  @param pixel Callable (size_t index) returning the RGB565 value of a pixel.
 *  @param sink  Callable (const uint8_t* data, size_t len) receiving the wire bytes.
 */
template <typename PIXEL, typename SINK>
inline void displayEncode(size_t count, PixelFormat fmt, PIXEL pixel, SINK sink) {
    uint8_t scratch[kDisplayScratchBytes];
    size_t n = 0;
    for (size_t i = 0; i < count; i++) {
        n += displayPutPixel(scratch + n, pixel(i), fmt);
        if (n == sizeof(scratch)) {
            sink(scratch, n);
            n = 0;
        }
    }
    if (n != 0) sink(scratch, n);
}

/** @brief Hand the wire bytes of @p count pixels of one colour to @p sink, reusing one buffer.
 *
 *  @param color RGB565 value.
 *  @param count Number of pixels (may exceed SIZE_MAX of a 16-bit target).
 *  @param fmt   Wire format.
 *  @param sink  Callable (const uint8_t* data, size_t len).
 */
template <typename SINK>
inline void displayEncodeFill(uint16_t color, uint32_t count, PixelFormat fmt, SINK sink) {
    if (count == 0) return;
    uint8_t scratch[kDisplayScratchBytes];
    const size_t bpp = displayBytesPerPixel(fmt);
    const size_t capacity = sizeof(scratch) / bpp;
    const size_t pixels = count < capacity ? static_cast<size_t>(count) : capacity;
    for (size_t i = 0; i < pixels; i++) displayPutPixel(scratch + i * bpp, color, fmt);
    while (count >= pixels) {
        sink(scratch, pixels * bpp);
        count -= pixels;
    }
    if (count != 0) sink(scratch, static_cast<size_t>(count) * bpp);
}

/** @brief Platform-independent part of the display connection (SPI + D/C#, RES#, BUSY).
 *
 * Bundles an SPI link to a display controller (OLED: SH1106; e-paper: SSD1683,
 * UC8276C; ...) with its side-band lines: D/C# (command/data), RES# (hardware
 * reset) and BUSY. RES# and BUSY are optional (an OLED has no BUSY line and may
 * tie RES# high): pass nullptr. Chip drivers call sendCommand() / sendData() /
 * readData() / reset() / waitBusy() and never touch D/C, RES, BUSY or CS.
 *
 * The BUSY polarity differs between controllers, so it is chip-level
 * knowledge: waitBusy() takes it as an argument and busyLevel() returns the
 * raw level.
 *
 * Chip select: by default every sendCommand() / sendData() / readData() byte
 * group is its own SPI transfer framed by CS; a command and its parameters are
 * separate CS windows and readData() uses one CS window per byte, as the
 * controllers' read timing diagrams show. sendCommand(..., holdCs = true), or a
 * beginHold() / endHold() pair around several calls, keeps CS# asserted across
 * them where the connection drives CS# itself (an OutputPin). Where the SPI
 * driver owns CS# (cs == nullptr) the hold has no effect and the framing stays
 * per transfer.
 *
 * No exceptions: an unsupported configuration (for example kHalfDuplexHW on a
 * platform without a 3-wire mode) makes valid() return false and turns every
 * bus operation into a no-op.
 *
 * Pixel streaming (colour TFTs): beginWrite(cmd) claims the bus and sends the
 * memory-write command, then sendData() / sendPixels() / sendFill() append to
 * the block until endWrite(). All three also work outside a write window, each
 * call framing itself. Conversion and fill go through a stack buffer of
 * kDisplayScratchBytes; nothing is allocated.
 *
 * Platform classes implement spiWrite(), spiRead(), delayUs(), delayMs() and
 * nowMs(), and may override claimBus() / releaseBus(). Header-only, no heap
 * allocation.
 *
 * @param cs           OutputPin for CS# (active low) when CS is driven here;
 *                     nullptr when the SPI driver owns CS.
 * @param dc           OutputPin for D/C# (low = command, high = data).
 * @param res          OutputPin for RES# (active low), or nullptr if not wired.
 * @param busy         InputPin for BUSY read with isHigh(), or nullptr if the
 *                     controller has no BUSY line.
 * @param wireMode     A DisplayWireMode value.
 * @param resetPulseUs RES# low time in microseconds (default 200, which meets
 *                     the UC8276C 50 us and SSD1683 200 us minimums).
 * @param resetSettleMs Wait after RES# is released in milliseconds (default 10).
 * @param enPin        Optional OutputPin for hardware enable/power control.
 * @param enActiveHigh True if the EN pin is active-high (default); false for active-low.
 */
class DisplayConnectionBase {
public:
    /** @brief Pass as the timeout to waitBusy() to wait without a limit. */
    static constexpr uint32_t kWaitForever = 0xFFFFFFFFu;

    DisplayConnectionBase(OutputPin* cs, OutputPin* dc, OutputPin* res, InputPin* busy,
                          DisplayWireMode wireMode = DisplayWireMode::kSimplex,
                          uint32_t resetPulseUs = 200, uint32_t resetSettleMs = 10,
                          OutputPin* enPin = nullptr, bool enActiveHigh = true)
        : _cs(cs), _dc(dc), _res(res), _busy(busy), _wireMode(wireMode),
          _resetPulseUs(resetPulseUs), _resetSettleMs(resetSettleMs),
          _enPin(enPin), _enActiveHigh(enActiveHigh) {
        if (_dc == nullptr) _valid = false;   // D/C# is the one mandatory side-band line
        if (_cs != nullptr)  _cs->set(true);
        if (_dc != nullptr)  _dc->set(false);
        if (_res != nullptr) _res->set(true);
    }

    virtual ~DisplayConnectionBase() = default;

    /** @brief False when the configuration is unsupported on this platform. */
    bool valid() const { return _valid; }

    /** @brief The configured wire mode. */
    DisplayWireMode wireMode() const { return _wireMode; }

    /** @brief Resume operation; asserts the hardware EN pin if wired. */
    void enable() {
        _enabled = true;
        if (_enPin != nullptr) _enPin->set(_enActiveHigh);
    }
    /** @brief Gate all bus operations; de-asserts the hardware EN pin if wired. */
    void disable() {
        _enabled = false;
        if (_enPin != nullptr) _enPin->set(!_enActiveHigh);
    }
    /** @brief Return the current software-gate state. */
    bool isEnabled() const { return _enabled; }

    /** @brief Hardware reset: RES# low for resetPulseUs, then high and wait resetSettleMs.
     *
     *  Does not wait for BUSY; chip drivers call waitBusy() afterwards with their
     *  polarity. No-op when disabled, invalid, or no RES# pin was given.
     */
    void reset() {
        if (!_enabled || !_valid || _res == nullptr) return;
        _res->set(false);
        delayUs(_resetPulseUs);
        _res->set(true);
        delayMs(_resetSettleMs);
    }

    /** @brief Block for @p ms milliseconds (for chips without a BUSY pin, e.g. a power-up wait). */
    void delay(uint32_t ms) { delayMs(ms); }

    /** @brief Block for @p us microseconds (for controllers that need a short gap between bytes). */
    void delayMicros(uint32_t us) { delayUs(us); }

    /** @brief Raw level of the BUSY line; false when no BUSY pin was given. */
    bool busyLevel() const {
        return _busy != nullptr && _busy->isHigh();
    }

    /** @brief Poll BUSY until it is no longer active.
     *
     *  @param busyActiveHigh True if the controller drives BUSY high while busy
     *         (SSD1683), false if it drives it low (UC8276C BUSY_N).
     *  @param timeoutMs Give up after this many milliseconds; kWaitForever waits
     *         without limit (default).
     *  @return true when the controller became ready or has no BUSY pin; false on timeout.
     */
    bool waitBusy(bool busyActiveHigh, uint32_t timeoutMs = kWaitForever) {
        if (_busy == nullptr) return true;
        uint32_t start = nowMs();
        while (_busy->isHigh() == busyActiveHigh) {
            if (timeoutMs != kWaitForever && static_cast<uint32_t>(nowMs() - start) >= timeoutMs)
                return false;
            delayMs(1);
        }
        return true;
    }

    /** @brief Send a command byte (D/C# low), then optional parameter bytes (D/C# high).
     *
     *  By default the command byte and the parameters are separate SPI transfers
     *  (separate CS windows). No-op if disabled or invalid.
     *
     *  @param cmd    Command byte.
     *  @param data   Parameter bytes, or nullptr for none.
     *  @param len    Number of parameter bytes.
     *  @param holdCs Keep one CS# window over command and parameters (only where
     *                the connection drives CS#). Ignored between beginHold() and
     *                endHold(), where CS# is already held.
     */
    void sendCommand(uint8_t cmd, const uint8_t* data = nullptr, size_t len = 0,
                     bool holdCs = false) {
        if (!_enabled || !_valid) return;
        bool hold = holdCs && !_held;
        if (hold) beginHold();
        _dc->set(false);
        spiWrite(&cmd, 1);
        if (data != nullptr && len > 0) {
            _dc->set(true);
            spiWrite(data, len);
        }
        if (hold) endHold();
    }

    /** @brief Assert CS# and keep it asserted until endHold().
     *
     *  For a command whose data is streamed in several pieces:
     *  beginHold(); sendCommand(cmd); sendData(...); sendData(...); endHold().
     *  No effect when disabled, invalid or when the SPI driver owns CS#.
     */
    void beginHold() {
        if (!_enabled || !_valid || _cs == nullptr) return;
        _cs->set(false);
        _held = true;
    }

    /** @brief Release a CS# hold started with beginHold(). */
    void endHold() {
        if (!_held) return;
        _held = false;
        _cs->set(true);
    }

    /** @brief Open a write window: claim the bus, assert CS#, send @p cmd, leave D/C# high.
     *
     *  Until endWrite() only sendData(), sendPixels() and sendFill() may be
     *  called; they append to one block. CS# stays low where this connection
     *  drives it. Does not nest (a second call is ignored). No-op if disabled or
     *  invalid.
     *
     *  @param cmd Memory-write command byte (e.g. RAMWR 0x2C), chosen by the chip driver.
     */
    void beginWrite(uint8_t cmd) {
        if (!_enabled || !_valid || _writing) return;
        claim();
        _writing = true;
        _dc->set(false);
        spiWrite(&cmd, 1);
        _dc->set(true);
    }

    /** @brief Close the write window: release CS# and the bus.
     *
     *  No-op without a matching beginWrite(). Releases even while disabled.
     */
    void endWrite() {
        if (!_writing) return;
        _writing = false;
        unclaim();
    }

    /** @brief Send RGB565 pixels given as big-endian bytes (wire order).
     *
     *  With kRGB565 the bytes pass through unchanged, like sendData(). No-op if
     *  disabled or invalid.
     *
     *  @param data  Pixel bytes, two per pixel.
     *  @param bytes Number of bytes; must be even.
     *  @param fmt   Wire format (default kRGB565).
     *  @return false (nothing sent) if @p bytes is odd; true otherwise.
     */
    bool sendPixels(const uint8_t* data, size_t bytes, PixelFormat fmt = PixelFormat::kRGB565) {
        if (bytes % 2 != 0) return false;
        if (fmt == PixelFormat::kRGB565) {
            sendData(data, bytes);
            return true;
        }
        if (!_enabled || !_valid || bytes == 0) return true;
        bool own = openStream();
        displayEncode(bytes / 2, fmt,
                      [data](size_t i) {
                          return static_cast<uint16_t>((data[2 * i] << 8) | data[2 * i + 1]);
                      },
                      [this](const uint8_t* d, size_t n) { spiWrite(d, n); });
        closeStream(own);
        return true;
    }

    /** @brief Send RGB565 pixels given as 16-bit values in host order. No-op if disabled or invalid.
     *  @param pixels Pixel values.
     *  @param count  Number of pixels.
     *  @param fmt    Wire format (default kRGB565).
     *  @return true.
     */
    bool sendPixels(const uint16_t* pixels, size_t count, PixelFormat fmt = PixelFormat::kRGB565) {
        if (!_enabled || !_valid || count == 0) return true;
        bool own = openStream();
        displayEncode(count, fmt, [pixels](size_t i) { return pixels[i]; },
                      [this](const uint8_t* d, size_t n) { spiWrite(d, n); });
        closeStream(own);
        return true;
    }

    /** @brief Send one colour @p count times without a count-sized buffer. No-op if disabled or invalid.
     *  @param color RGB565 value.
     *  @param count Number of pixels.
     *  @param fmt   Wire format (default kRGB565).
     */
    void sendFill(uint16_t color, uint32_t count, PixelFormat fmt = PixelFormat::kRGB565) {
        if (!_enabled || !_valid || count == 0) return;
        bool own = openStream();
        displayEncodeFill(color, count, fmt,
                          [this](const uint8_t* d, size_t n) { spiWrite(d, n); });
        closeStream(own);
    }

    /** @brief Wire the optional backlight pin (active high) and drive it low.
     *
     *  Low until the chip driver calls setBacklight(true), so uninitialised
     *  display RAM is not visible. Pass nullptr for no backlight control.
     *  @param bl OutputPin for the backlight.
     */
    void setBacklightPin(OutputPin* bl) {
        _bl = bl;
        if (_bl != nullptr) _bl->set(false);
    }

    /** @brief Drive the backlight pin. No-op without setBacklightPin() or if disabled. */
    void setBacklight(bool on) {
        if (_enabled && _bl != nullptr) _bl->set(on);
    }

    /** @brief Send data bytes (D/C# high) as one SPI transfer. No-op if disabled or invalid.
     *  @param data Bytes to send, e.g. a pixel plane.
     *  @param len  Number of bytes.
     */
    void sendData(const uint8_t* data, size_t len) {
        if (!_enabled || !_valid || len == 0) return;
        _dc->set(true);
        spiWrite(data, len);
    }

    /** @brief Read @p len bytes the controller drives after a read command (D/C# high).
     *
     *  One CS window per byte. A disabled connection fills @p buf with zeros.
     *
     *  @param buf Destination buffer, at least @p len bytes.
     *  @param len Number of bytes to read.
     *  @return false in kSimplex wire mode or when invalid (nothing read); true otherwise.
     */
    bool readData(uint8_t* buf, size_t len) {
        if (!_valid || _wireMode == DisplayWireMode::kSimplex) return false;
        if (!_enabled) {
            for (size_t i = 0; i < len; i++) buf[i] = 0;
            return true;
        }
        _dc->set(true);
        for (size_t i = 0; i < len; i++) spiRead(&buf[i], 1);
        return true;
    }

protected:
    /** @brief Send bytes as one CS-framed SPI transfer. */
    virtual void spiWrite(const uint8_t* data, size_t len) = 0;
    /** @brief Clock in bytes as one CS-framed SPI transfer. */
    virtual void spiRead(uint8_t* buf, size_t len) = 0;
    virtual void delayUs(uint32_t us) = 0;
    virtual void delayMs(uint32_t ms) = 0;
    /** @brief Monotonic millisecond counter (wraps; used with unsigned subtraction). */
    virtual uint32_t nowMs() = 0;

    /** @brief Claim the bus for several spiWrite() calls (default: nothing to claim). */
    virtual void claimBus() {}
    /** @brief Release what claimBus() claimed. */
    virtual void releaseBus() {}
    /** @brief True between claimBus() and releaseBus(). */
    bool busClaimed() const { return _busClaimed; }

    /** @brief Assert CS# (no-op when the SPI driver owns CS or CS# is held). */
    void csLow()  { if (_cs != nullptr && !_held) _cs->set(false); }
    /** @brief Release CS# (no-op when the SPI driver owns CS or CS# is held). */
    void csHigh() { if (_cs != nullptr && !_held) _cs->set(true); }

    /** @brief Mark the configuration unsupported; bus operations become no-ops. */
    void invalidate() { _valid = false; }

private:
    /** Claim the bus and assert CS# (where driven here) until unclaim(). */
    void claim() {
        claimBus();
        _busClaimed = true;
        if (_cs != nullptr && !_held) {
            _cs->set(false);
            _held = true;
            _claimedCs = true;
        }
    }
    void unclaim() {
        if (_claimedCs) {
            _claimedCs = false;
            _held = false;
            _cs->set(true);
        }
        _busClaimed = false;
        releaseBus();
    }
    /** Frame one pixel block: claims only outside a write window. */
    bool openStream() {
        bool own = !_writing;
        if (own) claim();
        _dc->set(true);
        return own;
    }
    void closeStream(bool own) {
        if (own) unclaim();
    }

    OutputPin*      _cs;
    OutputPin*      _dc;
    OutputPin*      _res;
    InputPin*       _busy;
    DisplayWireMode _wireMode;
    uint32_t        _resetPulseUs;
    uint32_t        _resetSettleMs;
    OutputPin*      _enPin;
    bool            _enActiveHigh;
    bool            _enabled = true;
    bool            _valid = true;
    bool            _held = false;
    bool            _writing = false;
    bool            _busClaimed = false;
    bool            _claimedCs = false;
    OutputPin*      _bl = nullptr;
};
