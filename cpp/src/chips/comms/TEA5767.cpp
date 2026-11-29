#include "TEA5767.h"

#ifdef __linux__
#include <unistd.h>
#define DELAY_MS(ms) usleep((ms) * 1000)
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
#define DELAY_MS(ms) k_sleep(K_MSEC(ms))
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))
#elif __has_include(<stm32f4xx_hal.h>)
#include <stm32f4xx_hal.h>
#define DELAY_MS(ms) HAL_Delay(ms)
#elif __has_include(<pico/time.h>)
#include <pico/time.h>
#define DELAY_MS(ms) sleep_ms(ms)
#else
#include <Arduino.h>
#define DELAY_MS(ms) delay(ms)
#endif

static const int32_t F_IF_HZ = 225000;
static const float FREQ_MIN_MHZ = 76.0f;
static const float FREQ_MAX_MHZ = 108.0f;

// Datasheet Fig 3: PLL and level ADC are valid 10 ms after a write.
static const uint16_t SETTLE_MS = 10;
// RF poll after a preset tune: 18 x 5 ms (+ the 10 ms settle = 100 ms).
static const uint16_t TUNE_POLL_MS = 5;
static const uint16_t TUNE_POLLS = 18;
// Search: poll every 10 ms, give up after 10 s.
static const uint16_t SEEK_POLL_MS = 10;
static const uint16_t SEEK_POLLS = 1000;

static int64_t fref_hz(uint8_t clock) { return clock == 0 ? 32768 : 50000; }

static bool in_range(float frequency_mhz) {
    return frequency_mhz >= FREQ_MIN_MHZ && frequency_mhz <= FREQ_MAX_MHZ;
}

uint16_t TEA5767Minimal::_freq_to_pll(float frequency_mhz, bool high_side, uint8_t clock) {
    // Quantize the input to 1 kHz first so float noise cannot move a rounding edge.
    int64_t f_hz = static_cast<int64_t>(frequency_mhz * 1000.0f + 0.5f) * 1000;
    int64_t f_lo = high_side ? f_hz + F_IF_HZ : f_hz - F_IF_HZ;
    int64_t fref = fref_hz(clock);
    // Round half up: floor((4*f_lo + fref/2) / fref).
    int64_t n = (8 * f_lo + fref) / (2 * fref);
    if (n < 0) n = 0;
    if (n > 0x3FFF) n = 0x3FFF;
    return static_cast<uint16_t>(n);
}

float TEA5767Minimal::_pll_to_freq(uint16_t pll, bool high_side, uint8_t clock) {
    int64_t lo_x4 = static_cast<int64_t>(pll) * fref_hz(clock);
    int64_t f_x4 = high_side ? lo_x4 - 4 * F_IF_HZ : lo_x4 + 4 * F_IF_HZ;
    // Round to the nearest 50 kHz.
    int64_t steps = (f_x4 + 100000) / 200000;
    return static_cast<float>(steps) / 20.0f;
}

TEA5767Minimal::TEA5767Minimal(Connection& connection, float frequency_mhz)
    : _connection(connection), _clock(0), _high_side(true), _muted(false) {
    if (frequency_mhz < FREQ_MIN_MHZ) frequency_mhz = FREQ_MIN_MHZ;
    if (frequency_mhz > FREQ_MAX_MHZ) frequency_mhz = FREQ_MAX_MHZ;
    _freq = frequency_mhz;
    uint16_t pll = _freq_to_pll(frequency_mhz, true, 0);
    _w[0] = static_cast<uint8_t>((pll >> 8) & 0x3F);
    _w[1] = static_cast<uint8_t>(pll & 0xFF);
    _w[2] = static_cast<uint8_t>((2 << _SSL_SHIFT) | _HLSI);
    _w[3] = _XTAL | _SMUTE | _HCC | _SNC;
    _w[4] = 0x00;
    _write();
    _wait_tuned();
}

void TEA5767Minimal::_write() {
    _connection.write(_w, 5);
    DELAY_MS(SETTLE_MS);
}

void TEA5767Minimal::_read(uint8_t* r) {
    _connection.read(r, 5);
}

void TEA5767Minimal::_set_pll(uint16_t pll) {
    _w[0] = static_cast<uint8_t>((_w[0] & 0xC0) | ((pll >> 8) & 0x3F));
    _w[1] = static_cast<uint8_t>(pll & 0xFF);
}

void TEA5767Minimal::_set_bit(uint8_t index, uint8_t mask, bool enable) {
    if (enable) _w[index] |= mask;
    else _w[index] = static_cast<uint8_t>(_w[index] & ~mask);
}

void TEA5767Minimal::_wait_tuned() {
    if (_w[3] & _STBY) return;
    uint8_t r[5];
    for (uint16_t i = 0; i < TUNE_POLLS; i++) {
        _read(r);
        if (r[0] & _RF) return;
        DELAY_MS(TUNE_POLL_MS);
    }
}

void TEA5767Minimal::_tune(float frequency_mhz) {
    _set_pll(_freq_to_pll(frequency_mhz, _high_side, _clock));
    _freq = frequency_mhz;
    _write();
    _wait_tuned();
}

bool TEA5767Minimal::set_frequency(float frequency_mhz) {
    if (!in_range(frequency_mhz)) return false;
    _tune(frequency_mhz);
    return true;
}

float TEA5767Minimal::frequency() {
    uint8_t r[5];
    _read(r);
    return _pll_to_freq(static_cast<uint16_t>(((r[0] & 0x3F) << 8) | r[1]), _high_side, _clock);
}

void TEA5767Minimal::mute(bool enable) {
    _muted = enable;
    _set_bit(0, _MUTE, enable);
    _write();
}

bool TEA5767Minimal::seek(bool up, float& frequency_mhz) {
    float f0 = _freq;
    float start = up ? f0 + 0.1f : f0 - 0.1f;
    _set_pll(_freq_to_pll(start, _high_side, _clock));
    _w[0] |= _SM | _MUTE;
    _set_bit(2, _SUD, up);
    _write();
    uint8_t r[5] = {0, 0, 0, 0, 0};
    bool done = false;
    for (uint16_t i = 0; i < SEEK_POLLS; i++) {
        _read(r);
        if (r[0] & _RF) { done = true; break; }
        DELAY_MS(SEEK_POLL_MS);
    }
    _w[0] = static_cast<uint8_t>(_w[0] & ~_SM);
    _set_bit(0, _MUTE, _muted);
    if (!done) {
        _tune(f0);
        return false;
    }
    uint16_t pll = static_cast<uint16_t>(((r[0] & 0x3F) << 8) | r[1]);
    _set_pll(pll);
    _write();
    if (r[0] & _BLF) {
        _tune(f0);
        return false;
    }
    _wait_tuned();
    _freq = _pll_to_freq(pll, _high_side, _clock);
    frequency_mhz = _freq;
    return true;
}

TEA5767Full::TEA5767Full(Connection& connection, float frequency_mhz)
    : TEA5767Minimal(connection, frequency_mhz), _band(BAND_US_EUROPE) {}

bool TEA5767Full::configure(uint8_t band, uint8_t clock, bool high_side_injection,
                            uint8_t de_emphasis, uint8_t search_stop_level) {
    if (band > 1 || clock > 2 || de_emphasis > 1 || search_stop_level < 1 || search_stop_level > 3) {
        return false;
    }
    _band = band;
    _clock = clock;
    _high_side = high_side_injection;
    _set_bit(3, _BL, band == BAND_JAPAN);
    _set_bit(3, _XTAL, clock == CLOCK_32K);
    _set_bit(4, _PLLREF, clock == CLOCK_6M5);
    _set_bit(2, _HLSI, high_side_injection);
    _set_bit(4, _DTC, de_emphasis == DE_EMPHASIS_75US);
    _w[2] = static_cast<uint8_t>((_w[2] & ~_SSL_MASK) | (search_stop_level << _SSL_SHIFT));
    _tune(_freq);
    return true;
}

void TEA5767Full::set_mono(bool enable) {
    _set_bit(2, _MS, enable);
    _write();
}

void TEA5767Full::set_channel_mute(bool left, bool right) {
    _set_bit(2, _ML, left);
    _set_bit(2, _MR, right);
    _write();
}

void TEA5767Full::set_soft_mute(bool enable) {
    _set_bit(3, _SMUTE, enable);
    _write();
}

void TEA5767Full::set_high_cut_control(bool enable) {
    _set_bit(3, _HCC, enable);
    _write();
}

void TEA5767Full::set_stereo_noise_cancel(bool enable) {
    _set_bit(3, _SNC, enable);
    _write();
}

void TEA5767Full::standby(bool enable) {
    _set_bit(3, _STBY, enable);
    _write();
    if (!enable) _wait_tuned();
}

bool TEA5767Full::set_port(uint8_t port, bool high) {
    if (port == 1) _set_bit(2, _SWP1, high);
    else if (port == 2) _set_bit(3, _SWP2, high);
    else return false;
    _write();
    return true;
}

void TEA5767Full::set_search_indicator(bool enable) {
    _set_bit(3, _SI, enable);
    _write();
}

bool TEA5767Full::is_ready() {
    uint8_t r[5];
    _read(r);
    return (r[0] & _RF) != 0;
}

bool TEA5767Full::band_limit_reached() {
    uint8_t r[5];
    _read(r);
    return (r[0] & _BLF) != 0;
}

bool TEA5767Full::is_stereo() {
    uint8_t r[5];
    _read(r);
    return (r[2] & _STEREO) != 0;
}

uint8_t TEA5767Full::signal_level() {
    uint8_t r[5];
    _read(r);
    return static_cast<uint8_t>(r[3] >> 4);
}

uint8_t TEA5767Full::if_counter() {
    uint8_t r[5];
    _read(r);
    return static_cast<uint8_t>(r[2] & 0x7F);
}

TEA5767Status TEA5767Full::read_status() {
    uint8_t r[5];
    _read(r);
    TEA5767Status s;
    s.frequency_mhz = _pll_to_freq(static_cast<uint16_t>(((r[0] & 0x3F) << 8) | r[1]), _high_side, _clock);
    s.ready = (r[0] & _RF) != 0;
    s.band_limit = (r[0] & _BLF) != 0;
    s.stereo = (r[2] & _STEREO) != 0;
    s.signal_level = static_cast<uint8_t>(r[3] >> 4);
    s.if_counter = static_cast<uint8_t>(r[2] & 0x7F);
    return s;
}
