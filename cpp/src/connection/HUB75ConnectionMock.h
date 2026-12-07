#pragma once
#include <vector>
#include "HUB75Connection.h"

/** @brief In-memory HUB75 connection for unit tests; no hardware.
 *
 * Runs the same validation, conversion and timing as the real connections,
 * keeps the converted planes and records every submitted frame. Host-only
 * (uses std::vector).
 *
 * @param pins   Pin numbers; defaults to a complete, distinct set.
 * @param mode   Timing model to emulate.
 * @param clockHz Shift clock in Hz.
 * @param enPin  Optional OutputPin for the enable line.
 * @param enActiveHigh True if the EN pin is active-high.
 */
class HUB75ConnectionMock : public HUB75Connection {
public:
    explicit HUB75ConnectionMock(const HUB75Pins& pins = defaultPins(),
                                 HUB75OeMode mode = HUB75OeMode::kSeparate,
                                 uint32_t clockHz = 10000000,
                                 OutputPin* enPin = nullptr, bool enActiveHigh = true)
        : HUB75Connection(pins, clockHz, enPin, enActiveHigh), _mode(mode) {}

    ~HUB75ConnectionMock() override { close(); }

    /** @brief A complete pin set with distinct numbers. */
    static HUB75Pins defaultPins() {
        HUB75Pins p;
        p.r1 = 0; p.g1 = 1; p.b1 = 2; p.r2 = 3; p.g2 = 4; p.b2 = 5;
        p.a = 6; p.b = 7; p.c = 8; p.d = 9; p.e = 10;
        p.clk = 11; p.lat = 12; p.oe = 13;
        return p;
    }

    /** @brief Every frame accepted since start(); a cleared frame is all zero. */
    const std::vector<std::vector<uint8_t>>& frames() const { return _frames; }

    /** @brief Level 0 ... 2^D-1 of the current planes at electrical (@p x, @p y), colour 0-2. */
    uint16_t level(uint32_t x, uint32_t y, uint8_t colour) const {
        const uint32_t row = y % scan();
        const uint8_t line = (uint8_t)((y / scan()) * 3 + colour);
        uint16_t value = 0;
        for (uint8_t p = 0; p < bitDepth(); p++) {
            const size_t index = ((size_t)row * bitDepth() + p) * columns() + x;
            value |= (uint16_t)(((_planes[index] >> line) & 1) << p);
        }
        return value;
    }

    /** @brief True while the outputs are forced off. */
    bool blanked() const { return _blanked; }
    /** @brief True while the emulated engine runs. */
    bool running() const { return _running; }
    /** @brief Bytes clocked out for driver initialisation: one entry per rising CLK edge,
     *  bit 0-5 data lines, bit 6 LAT.
     */
    const std::vector<uint8_t>& initClocks() const { return _initClocks; }
    /** @brief Make the next engine start fail, as an allocation or claim error would. */
    void failStart() { _failStart = true; }

protected:
    HUB75OeMode _oeMode() const override { return _mode; }

    bool _engineStart() override {
        if (_failStart) return false;
        _planes.assign((size_t)scan() * bitDepth() * columns(), 0);
        _running = true;
        return true;
    }

    void _engineStop() override {
        _running = false;
        _planes.clear();
    }

    void _engineWaitSwap() override {}

    void _engineSubmit(const uint8_t* rgb) override {
        packPlanes(_planes.data(), rgb);
        if (rgb) _frames.emplace_back(rgb, rgb + frameBytes());
        else _frames.emplace_back(frameBytes(), 0);
    }

    void _engineBrightness() override {}
    void _engineBlank(bool blank) override { _blanked = blank; }

    void _gpioWrite(int pin, bool high) override {
        const HUB75Pins& p = pins();
        const int lines[7] = {p.r1, p.g1, p.b1, p.r2, p.g2, p.b2, p.lat};
        for (int i = 0; i < 7; i++) {
            if (pin == lines[i]) _levels = (uint8_t)((_levels & ~(1 << i)) | (high << i));
        }
        if (pin == p.clk) {
            const bool sampled = invertClk() ? !high : high;
            if (sampled && !_sampled) _initClocks.push_back(_levels);
            _sampled = sampled;
        }
    }

private:
    HUB75OeMode _mode;
    std::vector<uint8_t> _planes;
    std::vector<std::vector<uint8_t>> _frames;
    std::vector<uint8_t> _initClocks;
    uint8_t _levels = 0;
    bool _sampled = false;
    bool _blanked = false;
    bool _running = false;
    bool _failStart = false;
};
