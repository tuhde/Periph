#pragma once
#include <stdint.h>
#include <stddef.h>
#include <vector>
#include "DisplayConnectionBase.h"

/** @brief In-memory fake display connection for unit tests — no hardware, no bus.
 *
 * Has the public interface of the real connections (sendCommand, sendData,
 * readData, reset, waitBusy, busyLevel, enable/disable) and records every call
 * in order in events(), so a chip-driver test can assert the exact command
 * stream and the reset/BUSY handling. Host-only (uses std::vector), like the
 * other connection mocks.
 *
 * beginWrite(), endWrite() and setBacklight() are recorded as their own events;
 * sendPixels() and sendFill() are recorded as one kData event per call holding
 * the wire bytes.
 *
 * @param wireMode kSimplex makes readData() return false, as the real
 *        connection does.
 */
class DisplayConnectionMock {
public:
    struct Event {
        enum Kind { kReset, kCommand, kData, kRead, kWaitBusy, kDelay, kBeginWrite, kEndWrite, kBacklight } kind;
        uint8_t               cmd = 0;               // kCommand, kBeginWrite
        std::vector<uint8_t>  bytes;                 // kCommand parameters / kData payload
        size_t                length = 0;            // kRead
        bool                  busyActiveHigh = false; // kWaitBusy
        uint32_t              timeoutMs = 0;         // kWaitBusy, kDelay (milliseconds, or microseconds when delayMicro)
        bool                  delayMicro = false;    // kDelay recorded by delayMicros()
        bool                  holdCs = false;        // kCommand / kData sent with CS# held
        bool                  level = false;         // kBacklight
    };

    explicit DisplayConnectionMock(DisplayWireMode wireMode = DisplayWireMode::kSimplex)
        : _wireMode(wireMode) {}

    bool valid() const { return true; }
    DisplayWireMode wireMode() const { return _wireMode; }

    void enable()  { _enabled = true; }
    void disable() { _enabled = false; }
    bool isEnabled() const { return _enabled; }

    void reset() {
        if (!_enabled) return;
        Event e; e.kind = Event::kReset;
        _events.push_back(e);
    }

    void delay(uint32_t ms) {
        Event e; e.kind = Event::kDelay; e.timeoutMs = ms;
        _events.push_back(e);
    }

    void delayMicros(uint32_t us) {
        Event e; e.kind = Event::kDelay; e.timeoutMs = us; e.delayMicro = true;
        _events.push_back(e);
    }

    bool busyLevel() const { return _busyHigh; }

    bool waitBusy(bool busyActiveHigh, uint32_t timeoutMs = DisplayConnectionBase::kWaitForever) {
        Event e; e.kind = Event::kWaitBusy;
        e.busyActiveHigh = busyActiveHigh;
        e.timeoutMs = timeoutMs;
        _events.push_back(e);
        return _ready;
    }

    void sendCommand(uint8_t cmd, const uint8_t* data = nullptr, size_t len = 0,
                     bool holdCs = false) {
        if (!_enabled) return;
        Event e; e.kind = Event::kCommand; e.cmd = cmd;
        e.holdCs = holdCs || _held;
        if (data != nullptr) e.bytes.assign(data, data + len);
        _events.push_back(e);
    }

    void sendData(const uint8_t* data, size_t len) {
        if (!_enabled) return;
        Event e; e.kind = Event::kData;
        e.holdCs = _held || _writing;
        e.bytes.assign(data, data + len);
        _events.push_back(e);
    }

    void beginWrite(uint8_t cmd) {
        if (!_enabled || _writing) return;
        _writing = true;
        Event e; e.kind = Event::kBeginWrite; e.cmd = cmd;
        _events.push_back(e);
    }

    void endWrite() {
        if (!_writing) return;
        _writing = false;
        Event e; e.kind = Event::kEndWrite;
        _events.push_back(e);
    }

    bool sendPixels(const uint8_t* data, size_t bytes, PixelFormat fmt = PixelFormat::kRGB565) {
        if (bytes % 2 != 0) return false;
        if (!_enabled || bytes == 0) return true;
        Event e = dataEvent();
        displayEncode(bytes / 2, fmt,
                      [data](size_t i) {
                          return static_cast<uint16_t>((data[2 * i] << 8) | data[2 * i + 1]);
                      },
                      [&e](const uint8_t* d, size_t n) { e.bytes.insert(e.bytes.end(), d, d + n); });
        _events.push_back(e);
        return true;
    }

    bool sendPixels(const uint16_t* pixels, size_t count, PixelFormat fmt = PixelFormat::kRGB565) {
        if (!_enabled || count == 0) return true;
        Event e = dataEvent();
        displayEncode(count, fmt, [pixels](size_t i) { return pixels[i]; },
                      [&e](const uint8_t* d, size_t n) { e.bytes.insert(e.bytes.end(), d, d + n); });
        _events.push_back(e);
        return true;
    }

    void sendFill(uint16_t color, uint32_t count, PixelFormat fmt = PixelFormat::kRGB565) {
        if (!_enabled || count == 0) return;
        Event e = dataEvent();
        displayEncodeFill(color, count, fmt,
                          [&e](const uint8_t* d, size_t n) { e.bytes.insert(e.bytes.end(), d, d + n); });
        _events.push_back(e);
    }

    void setBacklight(bool on) {
        if (!_enabled) return;
        _backlight = on;
        Event e; e.kind = Event::kBacklight; e.level = on;
        _events.push_back(e);
    }

    /** @brief Last backlight level set. */
    bool backlightLevel() const { return _backlight; }

    void beginHold() { if (_enabled) _held = true; }
    void endHold()   { _held = false; }

    /** @brief Return queued bytes (zero-padded when the queue runs dry); false in kSimplex. */
    bool readData(uint8_t* buf, size_t len) {
        if (_wireMode == DisplayWireMode::kSimplex) return false;
        if (!_enabled) {
            for (size_t i = 0; i < len; i++) buf[i] = 0;
            return true;
        }
        Event e; e.kind = Event::kRead; e.length = len;
        _events.push_back(e);
        for (size_t i = 0; i < len; i++) {
            if (_readPos < _readQueue.size()) buf[i] = _readQueue[_readPos++];
            else buf[i] = 0;
        }
        return true;
    }

    // ---- test controls -------------------------------------------------------------
    /** @brief Queue bytes that later readData() calls return, in order. */
    void queueRead(const uint8_t* data, size_t len) {
        _readQueue.insert(_readQueue.end(), data, data + len);
    }
    /** @brief Result returned by waitBusy(); false simulates a timeout. */
    void setReady(bool ready) { _ready = ready; }
    /** @brief Raw level returned by busyLevel(). */
    void setBusyLevel(bool high) { _busyHigh = high; }

    const std::vector<Event>& events() const { return _events; }

    /** @brief Number of reset() calls recorded. */
    size_t resetCount() const {
        size_t n = 0;
        for (size_t i = 0; i < _events.size(); i++) if (_events[i].kind == Event::kReset) n++;
        return n;
    }
    /** @brief Number of sendCommand() calls recorded. */
    size_t commandCount() const {
        size_t n = 0;
        for (size_t i = 0; i < _events.size(); i++) if (_events[i].kind == Event::kCommand) n++;
        return n;
    }

private:
    Event dataEvent() const {
        Event e; e.kind = Event::kData;
        e.holdCs = _held || _writing;
        return e;
    }

    bool                 _writing = false;
    bool                 _backlight = false;
    DisplayWireMode      _wireMode;
    bool                 _enabled = true;
    bool                 _ready = true;
    bool                 _busyHigh = false;
    bool                 _held = false;
    std::vector<Event>   _events;
    std::vector<uint8_t> _readQueue;
    size_t               _readPos = 0;
};
