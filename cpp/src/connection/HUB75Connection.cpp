#include "HUB75Connection.h"
#include <math.h>
#include <stdlib.h>

namespace {

const uint8_t kBayer[4][4] = {
    {0, 8, 2, 10},
    {12, 4, 14, 6},
    {3, 11, 1, 9},
    {15, 7, 13, 5},
};

const uint32_t kMaxClockHz = 25000000;
const uint32_t kMaxColumns = 8192;
const size_t kTableEntries = 3 * 256;

const uint16_t kLat = 1u << 6;
const uint16_t kOe = 1u << 7;

uint64_t streamPeriod(uint32_t columns, uint32_t scan, uint8_t bitDepth, uint32_t base,
                      uint32_t window, uint8_t* kOut) {
    uint8_t k = 0;
    while (k + 1 < bitDepth && ((uint64_t)base << (k + 1)) <= window) k++;
    uint64_t transmissions = k + 1u;
    for (uint8_t p = k + 1; p < bitDepth; p++) transmissions += 1ull << (p - k);
    if (kOut) *kOut = k;
    return (uint64_t)scan * columns * transmissions;
}

uint64_t separatePeriod(uint32_t columns, uint32_t scan, uint8_t bitDepth, uint32_t base,
                        uint32_t blanking) {
    uint64_t sum = 0;
    for (uint8_t p = 0; p < bitDepth; p++) {
        uint64_t slot = ((uint64_t)base << p) + blanking;
        sum += slot > columns ? slot : columns;
    }
    return sum * scan;
}

bool finite01(float v) { return v >= 0.0f && v <= 1.0f; }
bool positive(float v) { return v > 0.0f && v < 1e6f; }
bool validGamma(const HUB75Rgb& v) { return positive(v.r) && positive(v.g) && positive(v.b); }
bool validGain(const HUB75Rgb& v) { return finite01(v.r) && finite01(v.g) && finite01(v.b); }
bool sameRgb(const HUB75Rgb& x, const HUB75Rgb& y) { return x.r == y.r && x.g == y.g && x.b == y.b; }

}  // namespace

HUB75Timing hub75Timing(HUB75OeMode mode, uint32_t columns, uint32_t scan, uint8_t bitDepth,
                        uint32_t clockHz, uint32_t minRefreshHz, uint32_t blankingNs) {
    HUB75Timing timing;
    if (!columns || !scan || !bitDepth || !clockHz || !minRefreshHz) return timing;
    uint64_t blanking = ((uint64_t)blankingNs * clockHz + 999999999ull) / 1000000000ull;
    // A stream transmission needs one blank word for the address change and one for LAT.
    if (mode == HUB75OeMode::kStream && blanking < 2) blanking = 2;
    if (blanking > 0x7FFFFFFFull) return timing;
    timing.blanking = (uint32_t)blanking;

    const uint64_t limit = clockHz / minRefreshHz;  // longest frame period
    uint64_t low = 1;
    uint64_t high;
    if (mode == HUB75OeMode::kStream) {
        if (columns <= timing.blanking) return timing;
        high = columns - timing.blanking;
    } else {
        high = limit;
    }
    uint32_t best = 0;
    while (low <= high) {
        uint32_t base = (uint32_t)((low + high) / 2);
        uint64_t period = mode == HUB75OeMode::kStream
            ? streamPeriod(columns, scan, bitDepth, base, columns - timing.blanking, nullptr)
            : separatePeriod(columns, scan, bitDepth, base, timing.blanking);
        if (period <= limit) {
            best = base;
            low = (uint64_t)base + 1;
        } else {
            high = (uint64_t)base - 1;
        }
    }
    if (!best) return timing;
    timing.base = best;
    timing.framePeriod = mode == HUB75OeMode::kStream
        ? streamPeriod(columns, scan, bitDepth, best, columns - timing.blanking, &timing.k)
        : separatePeriod(columns, scan, bitDepth, best, timing.blanking);
    timing.valid = true;
    return timing;
}

uint32_t hub75OnTime(uint32_t window, uint8_t brightness) {
    return (uint32_t)(((uint64_t)window * brightness * 2 + 255) / 510);
}

uint16_t hub75TableValue(uint8_t bitDepth, float gain, float gamma, uint8_t value) {
    const double full = 32.0 * ((1u << bitDepth) - 1u);
    return (uint16_t)floor(full * gain * pow(value / 255.0, (double)gamma) + 0.5);
}

uint16_t hub75Quantise(uint16_t tableValue, HUB75Dither dither, uint32_t x, uint32_t y) {
    if (dither == HUB75Dither::kOrdered) {
        return (uint16_t)(((uint32_t)tableValue + 2u * kBayer[y & 3][x & 3] + 1u) >> 5);
    }
    return (uint16_t)(((uint32_t)tableValue + 16u) >> 5);
}

void hub75StreamControl(uint16_t* buffer, uint32_t columns, uint32_t scan, uint8_t bitDepth,
                        const HUB75Timing& timing, uint8_t brightness, uint32_t swapMask) {
    const uint32_t lead = timing.blanking / 2;
    for (uint32_t row = 0; row < scan; row++) {
        for (uint8_t p = 0; p < bitDepth; p++) {
            // The displayed data is that of the previous transmission. Planes above
            // k follow a plane with the same window on the same row, so their
            // repeats can reuse this buffer unchanged.
            uint32_t shownRow = row;
            uint8_t shownPlane = p ? p - 1 : bitDepth - 1;
            if (!p) shownRow = (row + scan - 1) % scan;
            if (shownPlane > timing.k) shownPlane = timing.k;
            const uint32_t on = hub75OnTime(timing.base << shownPlane, brightness);
            uint16_t* words = buffer + ((size_t)row * bitDepth + p) * columns;
            for (uint32_t x = 0; x < columns; x++) {
                uint16_t control = (uint16_t)(shownRow << 8);
                if (x < lead || x >= lead + on) control |= kOe;
                if (x == columns - 1) control |= kLat;
                uint16_t& word = words[x ^ swapMask];
                word = (uint16_t)((word & 0x3F) | control);
            }
        }
    }
}

HUB75Connection::HUB75Connection(const HUB75Pins& pins, uint32_t clockHz, OutputPin* enPin,
                                 bool enActiveHigh)
    : Connection(nullptr, enPin, enActiveHigh), _pins(pins), _clockHz(clockHz) {}

HUB75Connection::~HUB75Connection() {
    free(_tables);
    free(_panelSet);
}

uint8_t HUB75Connection::addressBits() const {
    uint8_t bits = 0;
    while ((1u << bits) < _scan) bits++;
    return bits;
}

float HUB75Connection::refreshHz() const {
    return _timing.valid ? (float)_effectiveClock / (float)_timing.framePeriod : 0.0f;
}

bool HUB75Connection::_checkPins() const {
    const int used[] = {_pins.r1, _pins.g1, _pins.b1, _pins.r2, _pins.g2, _pins.b2,
                        _pins.clk, _pins.lat, _pins.oe,
                        _pins.a, _pins.b, _pins.c, _pins.d, _pins.e};
    const size_t count = 9u + addressBits();
    for (size_t i = 0; i < count; i++) {
        if (used[i] < 0) return false;
        for (size_t j = 0; j < i; j++) {
            if (used[i] == used[j]) return false;
        }
    }
    return true;
}

bool HUB75Connection::_configure(const HUB75PanelConfig& config) {
    if (!config.width || !config.chain) return false;
    if (config.height != 16 && config.height != 32 && config.height != 64) return false;
    const uint32_t scan = config.scan ? config.scan : config.height / 2;
    if (scan != 2 && scan != 4 && scan != 8 && scan != 16 && scan != 32) return false;
    if ((config.height / 2) % scan) return false;
    const uint32_t fold = config.height / (2 * scan);
    const uint64_t columns = (uint64_t)config.width * config.chain * fold;
    if (columns > kMaxColumns) return false;
    if (!_clockHz || _clockHz > kMaxClockHz || !config.maxClockHz) return false;
    if (config.bitDepth < 1 || config.bitDepth > 10) return false;
    if (!validGamma(config.gamma) || !validGain(config.gain)) return false;
    if (!config.minRefreshHz) return false;
    if (config.panelCorrection) {
        if (config.panelCorrectionCount != config.chain) return false;
        for (size_t i = 0; i < config.chain; i++) {
            const HUB75Correction& c = config.panelCorrection[i];
            if (c.hasGamma && !validGamma(c.gamma)) return false;
            if (c.hasGain && !validGain(c.gain)) return false;
        }
    }
    if (config.driverInitCount) {
        if (!config.driverInit || columns % 16) return false;
        for (size_t i = 0; i < config.driverInitCount; i++) {
            if (!config.driverInit[i].latchClocks || config.driverInit[i].latchClocks > columns) return false;
        }
    }

    _columns = (uint32_t)columns;
    _panelColumns = config.width * fold;
    _chain = config.chain;
    _scan = (uint8_t)scan;
    _bitDepth = config.bitDepth;
    _brightness = config.brightness;
    _dither = config.dither;
    _invertClk = config.invertClk;
    return _checkPins();
}

bool HUB75Connection::_buildTables(const HUB75PanelConfig& config) {
    _panelSet = (uint8_t*)malloc(_chain);
    if (!_panelSet) return false;

    // Count the distinct corrections, then build one table set for each.
    size_t sets = 0;
    uint16_t firstOfSet[256];
    for (uint16_t panel = 0; panel < _chain; panel++) {
        const HUB75Correction* c = config.panelCorrection ? &config.panelCorrection[panel] : nullptr;
        const HUB75Rgb gamma = c && c->hasGamma ? c->gamma : config.gamma;
        const HUB75Rgb gain = c && c->hasGain ? c->gain : config.gain;
        size_t set = 0;
        for (; set < sets; set++) {
            const HUB75Correction* o = config.panelCorrection ? &config.panelCorrection[firstOfSet[set]] : nullptr;
            if (sameRgb(gamma, o && o->hasGamma ? o->gamma : config.gamma) &&
                sameRgb(gain, o && o->hasGain ? o->gain : config.gain)) break;
        }
        if (set == sets) {
            if (sets >= 256) return false;
            firstOfSet[sets++] = panel;
        }
        _panelSet[panel] = (uint8_t)set;
    }

    _tables = (uint16_t*)malloc(sets * kTableEntries * sizeof(uint16_t));
    if (!_tables) return false;
    for (size_t set = 0; set < sets; set++) {
        const HUB75Correction* c = config.panelCorrection ? &config.panelCorrection[firstOfSet[set]] : nullptr;
        const HUB75Rgb gamma = c && c->hasGamma ? c->gamma : config.gamma;
        const HUB75Rgb gain = c && c->hasGain ? c->gain : config.gain;
        const float gammas[3] = {gamma.r, gamma.g, gamma.b};
        const float gains[3] = {gain.r, gain.g, gain.b};
        for (uint8_t colour = 0; colour < 3; colour++) {
            for (uint16_t v = 0; v < 256; v++) {
                _tables[set * kTableEntries + colour * 256u + v] =
                    hub75TableValue(_bitDepth, gains[colour], gammas[colour], (uint8_t)v);
            }
        }
    }
    return true;
}

void HUB75Connection::_sendDriverInit(const HUB75PanelConfig& config) {
    const int data[6] = {_pins.r1, _pins.g1, _pins.b1, _pins.r2, _pins.g2, _pins.b2};
    const bool idle = _invertClk;
    _gpioWrite(_pins.oe, true);
    _gpioWrite(_pins.clk, idle);
    _gpioWrite(_pins.lat, false);
    for (size_t entry = 0; entry < config.driverInitCount; entry++) {
        const HUB75DriverInit& init = config.driverInit[entry];
        for (uint32_t i = 0; i < _columns; i++) {
            const bool bit = (init.registerWord >> (15 - (i % 16))) & 1;
            for (uint8_t line = 0; line < 6; line++) _gpioWrite(data[line], bit);
            _gpioWrite(_pins.lat, i >= _columns - init.latchClocks);
            _gpioDelay();
            _gpioWrite(_pins.clk, !idle);
            _gpioDelay();
            _gpioWrite(_pins.clk, idle);
        }
        _gpioWrite(_pins.lat, false);
        _gpioDelay();
    }
    for (uint8_t line = 0; line < 6; line++) _gpioWrite(data[line], false);
}

bool HUB75Connection::start(const HUB75PanelConfig& config) {
    _setOk(false);
    if (_state != State::kNew || !_valid) return false;
    bool good = _configure(config);
    if (good) {
        const uint32_t requested = _clockHz < config.maxClockHz ? _clockHz : config.maxClockHz;
        _effectiveClock = _engineClock(requested);
        _timing = hub75Timing(_oeMode(), _columns, _scan, _bitDepth, _effectiveClock,
                              config.minRefreshHz, config.blankingNs);
        good = _timing.valid && _buildTables(config);
    }
    if (good) {
        if (config.driverInitCount) _sendDriverInit(config);
        good = _engineStart();
    }
    if (!good) {
        free(_tables);
        free(_panelSet);
        _tables = nullptr;
        _panelSet = nullptr;
        _timing = HUB75Timing();
        _valid = false;
        return false;
    }
    _state = State::kRunning;
    if (!isEnabled()) _engineBlank(true);
    _setOk(true);
    return true;
}

bool HUB75Connection::_running() {
    const bool running = _state == State::kRunning;
    _setOk(running);
    return running;
}

void HUB75Connection::writeFrame(const uint8_t* data, size_t len) {
    if (!_running()) return;
    if (!isEnabled()) return;
    if (!data || len != frameBytes()) {
        _setOk(false);
        return;
    }
    _engineWaitSwap();
    _engineSubmit(data);
}

void HUB75Connection::clear() {
    if (!_running()) return;
    if (!isEnabled()) return;
    _engineWaitSwap();
    _engineSubmit(nullptr);
}

void HUB75Connection::setBrightness(uint8_t level) {
    if (!_running()) return;
    _brightness = level;
    _engineBrightness();
}

void HUB75Connection::waitFrame() {
    if (!_running()) return;
    _engineWaitSwap();
}

void HUB75Connection::enable() {
    Connection::enable();
    if (_state == State::kRunning) _engineBlank(false);
}

void HUB75Connection::disable() {
    if (_state == State::kRunning) _engineBlank(true);
    Connection::disable();
}

void HUB75Connection::close() {
    if (_state == State::kRunning) _engineStop();
    _state = State::kClosed;
    free(_tables);
    free(_panelSet);
    _tables = nullptr;
    _panelSet = nullptr;
}

void HUB75Connection::_write(const uint8_t* data, size_t len) {
    writeFrame(data, len);
}

void HUB75Connection::_read(uint8_t* buf, size_t len) {
    memset(buf, 0, len);
    _setOk(false);
}

void HUB75Connection::_write_read(const uint8_t* /*data*/, size_t /*data_len*/,
                                  uint8_t* buf, size_t buf_len) {
    memset(buf, 0, buf_len);
    _setOk(false);
}

template <typename Word>
void HUB75Connection::_pack(Word* planes, const uint8_t* rgb, uint32_t swapMask) const {
    for (uint32_t row = 0; row < _scan; row++) {
        Word* rowWords = planes + (size_t)row * _bitDepth * _columns;
        for (uint32_t x = 0; x < _columns; x++) {
            uint16_t level[6] = {0, 0, 0, 0, 0, 0};
            if (rgb) {
                // The first column shifted travels to the far end of the chain.
                const uint32_t panel = _chain - 1u - x / _panelColumns;
                const uint16_t* table = _tables + _panelSet[panel] * kTableEntries;
                for (uint8_t half = 0; half < 2; half++) {
                    const uint32_t y = row + half * _scan;
                    const uint8_t* pixel = rgb + ((size_t)y * _columns + x) * 3;
                    for (uint8_t colour = 0; colour < 3; colour++) {
                        level[half * 3 + colour] =
                            hub75Quantise(table[colour * 256u + pixel[colour]], _dither, x, y);
                    }
                }
            }
            Word* word = rowWords + (x ^ swapMask);
            for (uint8_t p = 0; p < _bitDepth; p++, word += _columns) {
                uint8_t bits = 0;
                for (uint8_t line = 0; line < 6; line++) bits |= ((level[line] >> p) & 1u) << line;
                *word = (Word)((*word & (Word)~0x3F) | bits);
            }
        }
    }
}

void HUB75Connection::packPlanes(uint8_t* planes, const uint8_t* rgb, uint32_t swapMask) const {
    _pack(planes, rgb, swapMask);
}

void HUB75Connection::packPlanes(uint16_t* planes, const uint8_t* rgb, uint32_t swapMask) const {
    _pack(planes, rgb, swapMask);
}
