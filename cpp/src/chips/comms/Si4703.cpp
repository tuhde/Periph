#include "Si4703.h"

#ifdef __linux__
#include <unistd.h>
#define DELAY_MS(ms) usleep((ms) * 1000)
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
#define DELAY_MS(ms) k_sleep(K_MSEC(ms))
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms) ? pdMS_TO_TICKS(ms) : 1)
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

static const uint32_t BASE_KHZ[3] = {87500, 76000, 76000};
static const uint32_t TOP_KHZ[3] = {108000, 108000, 90000};
static const uint16_t SPACE_KHZ[3] = {200, 100, 50};
static const uint16_t DEVICEID = 0x1242;

void Si4703Minimal::reset_2wire(OutputPin& rst, OutputPin* sdio) {
    if (sdio) sdio->set(false);
    rst.set(false);
    DELAY_MS(1);
    rst.set(true);
    DELAY_MS(1);
}

Si4703Minimal::Si4703Minimal(Connection& connection, float frequency_mhz, uint8_t volume,
                             bool crystal_oscillator)
    : _connection(connection), _xosc(crystal_oscillator), _freq_mhz(frequency_mhz) {
    for (uint8_t i = 0; i < 6; i++) _regs[i] = 0;
    if (volume > 15 || !_in_band(frequency_mhz)) return;

    uint16_t w[16];
    _read_words(w, 16);
    if (w[6] != DEVICEID) return;
    for (uint8_t i = 0; i < 6; i++) _regs[i] = w[8 + i];
    if (_xosc) {
        _regs[5] = 0x8100;
        _write_regs(5);
        DELAY_MS(500);
    }
    _regs[0] = _DMUTE | _SKMODE | _ENABLE;
    _write_regs(0);
    DELAY_MS(110);
    _read_words(w, 16);
    _device = (w[7] >> 6) & 0x0F;
    _revision = (w[7] >> 10) & 0x3F;
    _firmware = w[7] & 0x3F;

    _regs[2] = _DE;
    _regs[3] = (0x19 << 8) | (SPACE_100K << 4) | volume;
    _regs[4] = (4 << 4) | 8;
    _write_regs(4);
    _found = set_frequency(frequency_mhz);
}

void Si4703Minimal::_write_regs(uint8_t last) {
    uint8_t buf[12];
    for (uint8_t i = 0; i <= last; i++) {
        buf[i * 2] = static_cast<uint8_t>(_regs[i] >> 8);
        buf[i * 2 + 1] = static_cast<uint8_t>(_regs[i] & 0xFF);
    }
    _connection.write(buf, (last + 1) * 2);
}

void Si4703Minimal::_read_words(uint16_t* words, uint8_t count) {
    uint8_t buf[32];
    _connection.read(buf, count * 2);
    for (uint8_t i = 0; i < count; i++) {
        words[i] = (static_cast<uint16_t>(buf[i * 2]) << 8) | buf[i * 2 + 1];
    }
}

bool Si4703Minimal::_wait_stc(bool set, uint16_t poll_ms, uint32_t timeout_ms, uint16_t* status) {
    uint32_t elapsed = 0;
    for (;;) {
        _read_words(status, 2);
        if (((status[0] & _STC) != 0) == set) return true;
        if (elapsed >= timeout_ms) return false;
        DELAY_MS(poll_ms);
        elapsed += poll_ms;
    }
}

bool Si4703Minimal::_in_band(float frequency_mhz) const {
    int32_t khz = static_cast<int32_t>(frequency_mhz * 1000.0f + 0.5f);
    return khz >= static_cast<int32_t>(BASE_KHZ[_band]) && khz <= static_cast<int32_t>(TOP_KHZ[_band]);
}

uint16_t Si4703Minimal::_chan(float frequency_mhz) const {
    int32_t khz = static_cast<int32_t>(frequency_mhz * 1000.0f + 0.5f);
    return static_cast<uint16_t>((khz - static_cast<int32_t>(BASE_KHZ[_band]) + SPACE_KHZ[_space] / 2) /
                                 SPACE_KHZ[_space]);
}

float Si4703Minimal::_chan_to_freq(uint16_t chan) const {
    return (BASE_KHZ[_band] + static_cast<uint32_t>(chan) * SPACE_KHZ[_space]) / 1000.0f;
}

bool Si4703Minimal::set_frequency(float frequency_mhz) {
    if (_standby || !_in_band(frequency_mhz)) return false;
    uint16_t status[2];
    _regs[1] = _TUNE | _chan(frequency_mhz);
    _write_regs(1);
    DELAY_MS(60);
    bool ok = _wait_stc(true, 10, 500, status);
    _regs[1] &= ~_TUNE;
    _write_regs(1);
    ok = _wait_stc(false, 10, 100, status) && ok;
    if (ok) _freq_mhz = frequency_mhz;
    return ok;
}

float Si4703Minimal::frequency() {
    if (_standby) return 0.0f;
    uint16_t status[2];
    _read_words(status, 2);
    return _chan_to_freq(status[1] & 0x03FF);
}

void Si4703Minimal::set_volume(uint8_t level) {
    if (level > 15) return;
    _regs[3] = (_regs[3] & ~0x000F) | level;
    _write_regs(3);
}

void Si4703Minimal::mute(bool enable) {
    if (enable) _regs[0] &= ~_DMUTE;
    else _regs[0] |= _DMUTE;
    _write_regs(0);
}

bool Si4703Minimal::seek(bool up, float& frequency_mhz) {
    if (_standby) return false;
    if (up) _regs[0] |= _SEEKUP;
    else _regs[0] &= ~_SEEKUP;
    _regs[0] |= _SEEK;
    _write_regs(0);
    uint32_t channels = (TOP_KHZ[_band] - BASE_KHZ[_band]) / SPACE_KHZ[_space] + 1;
    uint16_t status[2];
    bool ok = _wait_stc(true, _xosc ? 200 : 50, 60 * channels + 1000, status);
    _regs[0] &= ~_SEEK;
    _write_regs(0);
    uint16_t tmp[2];
    _wait_stc(false, 10, 100, tmp);
    if (!ok || (status[0] & _SFBL)) return false;
    _freq_mhz = _chan_to_freq(status[1] & 0x03FF);
    frequency_mhz = _freq_mhz;
    return true;
}

// ---------------------------------------------------------------------------

Si4703Full* Si4703Full::_activeInstance = nullptr;

Si4703Full::Si4703Full(Connection& connection, float frequency_mhz, uint8_t volume, bool crystal_oscillator)
    : Si4703Minimal(connection, frequency_mhz, volume, crystal_oscillator) {}

void Si4703Full::configure(uint8_t band, uint8_t space, uint8_t de_emphasis_us, bool seek_wrap) {
    if (band > 2 || space > 2 || (de_emphasis_us != 50 && de_emphasis_us != 75) || _standby) return;
    _band = band;
    _space = space;
    if (de_emphasis_us == 50) _regs[2] |= _DE;
    else _regs[2] &= ~_DE;
    _regs[3] = (_regs[3] & ~0x00F0) | (space << 4) | (band << 6);
    if (seek_wrap) _regs[0] &= ~_SKMODE;
    else _regs[0] |= _SKMODE;
    _write_regs(3);
    float base = BASE_KHZ[band] / 1000.0f;
    float top = TOP_KHZ[band] / 1000.0f;
    float f = _freq_mhz < base ? base : (_freq_mhz > top ? top : _freq_mhz);
    set_frequency(f);
}

void Si4703Full::configure_seek(uint8_t threshold, uint8_t snr, uint8_t impulse) {
    if (threshold > 127 || snr > 7 || impulse > 15) return;
    _regs[3] = (_regs[3] & 0x00FF) | (static_cast<uint16_t>(threshold) << 8);
    _regs[4] = (_regs[4] & ~0x00FF) | (snr << 4) | impulse;
    _write_regs(4);
}

void Si4703Full::set_mono(bool enable) {
    if (enable) _regs[0] |= _MONO;
    else _regs[0] &= ~_MONO;
    _write_regs(0);
}

void Si4703Full::set_softmute(bool enable, uint8_t rate, uint8_t attenuation) {
    if (rate > 3 || attenuation > 3) return;
    if (enable) _regs[0] &= ~_DSMUTE;
    else _regs[0] |= _DSMUTE;
    _regs[4] = (_regs[4] & 0x0FFF) | (static_cast<uint16_t>(rate) << 14) | (static_cast<uint16_t>(attenuation) << 12);
    _write_regs(4);
}

void Si4703Full::set_extended_volume_range(bool enable) {
    if (enable) _regs[4] |= _VOLEXT;
    else _regs[4] &= ~_VOLEXT;
    _write_regs(4);
}

void Si4703Full::set_stereo_blend(uint8_t range) {
    if (range > 3) return;
    _regs[2] = (_regs[2] & ~0x00C0) | (range << 6);
    _write_regs(2);
}

void Si4703Full::set_agc(bool enable) {
    if (enable) _regs[2] &= ~_AGCD;
    else _regs[2] |= _AGCD;
    _write_regs(2);
}

void Si4703Full::set_gpio(uint8_t pin, uint8_t mode) {
    if (pin < 1 || pin > 3 || mode > 3) return;
    if (pin == 1 && mode == GPIO_FUNCTION) return;
    if (pin == 3 && _xosc) return;
    static const uint8_t shifts[3] = {0, 2, 4};
    uint8_t shift = shifts[pin - 1];
    _regs[2] = (_regs[2] & ~(3 << shift)) | (mode << shift);
    _write_regs(2);
}

uint8_t Si4703Full::signal_strength() {
    if (_standby) return 0;
    uint16_t w[1];
    _read_words(w, 1);
    return static_cast<uint8_t>(w[0] & 0xFF);
}

bool Si4703Full::is_stereo() {
    if (_standby) return false;
    uint16_t w[1];
    _read_words(w, 1);
    return (w[0] & _ST) != 0;
}

bool Si4703Full::is_station() {
    if (_standby) return false;
    uint16_t w[1];
    _read_words(w, 1);
    return !(w[0] & _AFCRL) && (w[0] & 0xFF) >= (_regs[3] >> 8);
}

void Si4703Full::enable_rds(bool enable) {
    if (!has_rds()) return;
    if (enable) {
        _regs[2] |= _RDS;
        _regs[0] |= _RDSM;
    } else {
        _regs[2] &= ~_RDS;
        _regs[0] &= ~_RDSM;
    }
    _write_regs(2);
}

bool Si4703Full::rds_synchronized() {
    if (_standby) return false;
    uint16_t w[1];
    _read_words(w, 1);
    return (w[0] & _RDSS) != 0;
}

bool Si4703Full::rds_ready() {
    if (_standby) return false;
    uint16_t w[1];
    _read_words(w, 1);
    return (w[0] & _RDSR) != 0;
}

bool Si4703Full::read_rds_group(uint16_t& block_a, uint16_t& block_b, uint16_t& block_c, uint16_t& block_d,
                                uint8_t max_errors) {
    if (_standby || max_errors > 2) return false;
    uint16_t w[6];
    _read_words(w, 6);
    if (!(w[0] & _RDSR)) return false;
    uint8_t levels[4] = {static_cast<uint8_t>((w[0] >> 9) & 3), static_cast<uint8_t>((w[1] >> 14) & 3),
                         static_cast<uint8_t>((w[1] >> 12) & 3), static_cast<uint8_t>((w[1] >> 10) & 3)};
    for (uint8_t i = 0; i < 4; i++) {
        if (levels[i] > max_errors) return false;
    }
    block_a = w[2];
    block_b = w[3];
    block_c = w[4];
    block_d = w[5];
    return true;
}

void Si4703Full::_set_ahiz(bool enable) {
    uint16_t w[14];
    _read_words(w, 14);
    uint16_t reg7 = enable ? (w[13] | _AHIZEN) : (w[13] & ~_AHIZEN);
    uint8_t buf[12];
    for (uint8_t i = 0; i < 5; i++) {
        buf[i * 2] = static_cast<uint8_t>(_regs[i] >> 8);
        buf[i * 2 + 1] = static_cast<uint8_t>(_regs[i] & 0xFF);
    }
    buf[10] = static_cast<uint8_t>(reg7 >> 8);
    buf[11] = static_cast<uint8_t>(reg7 & 0xFF);
    _connection.write(buf, 12);
    _ahiz = enable;
}

void Si4703Full::standby(bool enable, bool audio_high_impedance) {
    if (enable) {
        if (_standby) return;
        _rds_before = (_regs[2] & _RDS) != 0;
        _mute_before = (_regs[0] & _DMUTE) != 0;
        _regs[2] &= ~_RDS;
        _write_regs(2);
        if (audio_high_impedance) _set_ahiz(true);
        _regs[0] = (_regs[0] & ~_DMUTE) | _ENABLE | _DISABLE;
        _write_regs(0);
        DELAY_MS(2);
        _regs[0] &= ~(_ENABLE | _DISABLE);
        _standby = true;
    } else {
        if (!_standby) return;
        if (_ahiz) _set_ahiz(false);
        if (_mute_before) _regs[0] |= _DMUTE;
        _regs[0] |= _ENABLE;
        _regs[0] &= ~_DISABLE;
        _write_regs(0);
        DELAY_MS(110);
        _standby = false;
        if (_rds_before) {
            _regs[2] |= _RDS;
            _write_regs(2);
        }
        set_frequency(_freq_mhz);
    }
}

void Si4703Full::part_info(uint8_t& device, uint8_t& revision, uint8_t& firmware) const {
    device = _device;
    revision = _revision;
    firmware = _firmware;
}

void Si4703Full::enable_interrupt(uint8_t source) {
    if (source & SOURCE_RDS_READY) _regs[2] |= _RDSIEN;
    if (source & SOURCE_SEEK_TUNE_COMPLETE) _regs[2] |= _STCIEN;
    _regs[2] = (_regs[2] & ~0x000C) | (GPIO_FUNCTION << 2);
    _write_regs(2);
}

void Si4703Full::disable_interrupt(uint8_t source) {
    if (source & SOURCE_RDS_READY) _regs[2] &= ~_RDSIEN;
    if (source & SOURCE_SEEK_TUNE_COMPLETE) _regs[2] &= ~_STCIEN;
    if (!(_regs[2] & (_RDSIEN | _STCIEN))) _regs[2] &= ~0x000C;
    _write_regs(2);
}

uint8_t Si4703Full::poll_interrupt() {
    uint16_t w[1];
    _read_words(w, 1);
    return static_cast<uint8_t>(((w[0] & _RDSR) ? SOURCE_RDS_READY : 0) |
                                ((w[0] & _STC) ? SOURCE_SEEK_TUNE_COMPLETE : 0));
}

void Si4703Full::on_interrupt(void (*callback)(uint8_t status)) {
    _callback = callback;
    _int_pin = _connection.intPin();
    _activeInstance = this;
    if (_int_pin) _int_pin->onEdge(&Si4703Full::_edge_trampoline, InputPin::kFalling);
}

void Si4703Full::off_interrupt() {
    if (_int_pin) _int_pin->offEdge(&Si4703Full::_edge_trampoline);
    _int_pin = nullptr;
    _callback = nullptr;
    if (_activeInstance == this) _activeInstance = nullptr;
}

void Si4703Full::_edge_trampoline() {
    if (_activeInstance) _activeInstance->_handle_edge();
}

void Si4703Full::_handle_edge() {
    uint8_t status = poll_interrupt();
    if (status && _callback) _callback(status);
}
