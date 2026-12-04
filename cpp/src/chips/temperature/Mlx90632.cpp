#include "Mlx90632.h"
#include <math.h>

#ifdef __linux__
#include <unistd.h>
static void periph_delay_ms(unsigned ms) { usleep(ms * 1000); }
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
static void periph_delay_ms(unsigned ms) { k_sleep(K_MSEC(ms)); }
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
static void periph_delay_ms(unsigned ms) { vTaskDelay(pdMS_TO_TICKS(ms) > 0 ? pdMS_TO_TICKS(ms) : 1); }
#elif __has_include(<stm32f4xx_hal.h>)
#include <stm32f4xx_hal.h>
static void periph_delay_ms(unsigned ms) { HAL_Delay(ms); }
#elif __has_include(<pico/time.h>)
#include <pico/time.h>
static void periph_delay_ms(unsigned ms) { sleep_ms(ms); }
#else
#include <Arduino.h>
static void periph_delay_ms(unsigned ms) { delay(ms); }
#endif

// EEPROM words.
static const uint16_t EE_ID0 = 0x2405;
static const uint16_t EE_PRODUCT_CODE = 0x2409;
static const uint16_t EE_P_R = 0x240C;
static const uint16_t EE_KA = 0x242F;
static const uint16_t EE_HA = 0x2481;
static const uint16_t EE_MEAS_1 = 0x24E1;
static const uint16_t EE_MEAS_2 = 0x24E2;
static const uint16_t EE_FIRST = 0x2400;
static const uint16_t EE_LAST = 0x24FF;

// Registers.
static const uint16_t REG_CONTROL = 0x3001;
static const uint16_t REG_I2C_CMD = 0x3005;
static const uint16_t REG_STATUS = 0x3FFF;
static const uint16_t RAM_BASE = 0x4000;  // RAM_1; RAM_n at RAM_BASE + n - 1

static const uint16_t CMD_RESET = 0x0006;
static const uint16_t CMD_EE_UNLOCK = 0x554C;
static const uint16_t STAT_NEW_DATA = 0x0001;
static const uint16_t STAT_BROWN_OUT = 0x0100;
static const uint16_t STAT_EEPROM_BUSY = 0x0200;
static const uint16_t CTRL_MODE = 0x0006;
static const uint16_t CTRL_SOC = 0x0008;
static const uint16_t CTRL_MEAS = 0x01F0;
static const uint16_t MEAS_EXTENDED = 0x11;
static const uint16_t REFRESH_MASK = 0x0700;

static const unsigned NEW_DATA_TIMEOUT_MS = 7000;
static const unsigned EEPROM_TIMEOUT_MS = 500;
static const unsigned POLL_MS = 2;
static const int ITERATIONS = 3;
static const size_t CHUNK_WORDS = 8;  // 16 bytes per burst (fits AVR's 32-byte Wire buffer)

// ── Minimal ───────────────────────────────────────────────────────────────

bool Mlx90632Minimal::_readWords(uint16_t address, uint16_t* words, size_t count) {
    uint8_t buf[2 * CHUNK_WORDS];
    size_t done = 0;
    while (done < count) {
        size_t n = count - done < CHUNK_WORDS ? count - done : CHUNK_WORDS;
        _connection.read((uint32_t)(address + done), buf, 2 * n);
        if (!_connection.ok()) { _error = Error::BUS; return false; }
        for (size_t i = 0; i < n; i++) words[done + i] = (uint16_t)((buf[2 * i] << 8) | buf[2 * i + 1]);
        done += n;
    }
    return true;
}

bool Mlx90632Minimal::_writeWord(uint16_t address, uint16_t value) {
    uint8_t data[2] = {(uint8_t)(value >> 8), (uint8_t)(value & 0xFF)};
    _connection.write((uint32_t)address, data, 2);
    if (!_connection.ok()) { _error = Error::BUS; return false; }
    return true;
}

bool Mlx90632Minimal::_waitEeprom() {
    for (unsigned waited = 0;; waited++) {
        uint16_t s;
        if (!_readWord(REG_STATUS, s)) return false;
        if (!(s & STAT_EEPROM_BUSY)) return true;
        if (waited >= EEPROM_TIMEOUT_MS) { _error = Error::EEPROM_BUSY; return false; }
        periph_delay_ms(1);
    }
}

bool Mlx90632Minimal::_initDevice() {
    if (!_waitEeprom()) return false;
    uint16_t cal[EE_KA - EE_P_R + 1];
    if (!_readWords(EE_P_R, cal, sizeof(cal) / sizeof(cal[0]))) return false;
    auto s32 = [&](int offset, int shift) {
        int32_t v = (int32_t)(((uint32_t)cal[offset + 1] << 16) | cal[offset]);
        return (double)v / ldexp(1.0, shift);
    };
    auto s16 = [&](int offset, int shift) { return (double)(int16_t)cal[offset] / ldexp(1.0, shift); };
    _pR = s32(0x00, 8);
    _pG = s32(0x02, 20);
    _pT = s32(0x04, 44);
    _pO = s32(0x06, 8);
    _ea = s32(0x18, 16);
    _eb = s32(0x1A, 8);
    _fa = s32(0x1C, 46);
    _fb = s32(0x1E, 36);
    _ga = s32(0x20, 36);
    _gb = s16(0x22, 10);
    _ka = s16(0x23, 10);
    uint16_t h[2];
    if (!_readWords(EE_HA, h, 2)) return false;
    _ha = (double)(int16_t)h[0] / 16384.0;
    _hb = (double)(int16_t)h[1] / 1024.0;
    uint16_t status, control;
    if (!_readWord(REG_STATUS, status)) return false;
    if (!_writeWord(REG_STATUS, (uint16_t)((status | STAT_BROWN_OUT) & ~STAT_NEW_DATA))) return false;
    if (!_readWord(REG_CONTROL, control)) return false;
    _extended = ((control & CTRL_MEAS) >> 4) == MEAS_EXTENDED;
    return true;
}

bool Mlx90632Minimal::init() {
    _error = Error::OK;
    return _initDevice();
}

bool Mlx90632Minimal::_waitNewData() {
    for (unsigned waited = 0;; waited += POLL_MS) {
        uint16_t s;
        if (!_readWord(REG_STATUS, s)) return false;
        if (s & STAT_NEW_DATA) return true;
        if (waited >= NEW_DATA_TIMEOUT_MS) { _error = Error::TIMEOUT; return false; }
        periph_delay_ms(POLL_MS);
    }
}

uint8_t Mlx90632Minimal::_ram(int16_t* out) {
    uint16_t w[9];
    uint8_t n = _extended ? 9 : 6;
    uint16_t address = _extended ? RAM_BASE + 51 : RAM_BASE + 3;  // RAM_52 / RAM_4
    if (!_readWords(address, w, n)) return 0;
    for (uint8_t i = 0; i < n; i++) out[i] = (int16_t)w[i];
    return n;
}

bool Mlx90632Minimal::_clearNewData() {
    uint16_t s;
    if (!_readWord(REG_STATUS, s)) return false;
    return _writeWord(REG_STATUS, (uint16_t)(s & ~STAT_NEW_DATA));
}

bool Mlx90632Minimal::_acquire(uint8_t& position, int16_t* ram) {
    if (!_waitNewData()) return false;
    uint16_t s;
    if (!_readWord(REG_STATUS, s)) return false;
    position = (s >> 2) & 0x1F;
    if (!_ram(ram)) return false;
    return _clearNewData();
}

void Mlx90632Minimal::_compute(uint8_t position, const int16_t* r, float& objectC, float& ambientC) const {
    double ambRaw = r[2], refRaw = r[5], s, fa;
    if (_extended) {
        s = (double)((int32_t)r[0] - r[1] - r[3] + r[4]) / 2.0 + r[6] + r[7];
        fa = _fa / 2.0;
    } else {
        s = position == 2 ? ((double)r[3] + r[4]) / 2.0 : ((double)r[0] + r[1]) / 2.0;
        fa = _fa;
    }
    double vrTa = refRaw + _gb * (ambRaw / 12.0);
    double amb = ((ambRaw / 12.0) / vrTa) * 524288.0;
    double d = amb - _pR;
    ambientC = (float)(_pO + d / _pG + _pT * d * d);
    double vrTo = refRaw + _ka * (ambRaw / 12.0);
    double sto = ((s / 12.0) / vrTo) * 524288.0;
    double taDut = (amb - _eb) / _ea + 25.0;
    double taK = taDut + 273.15;
    double taK4 = taK * taK * taK * taK;
    double to = 25.0;
    for (int i = 0; i < ITERATIONS; i++) {
        double alpha = _emissivity * fa * _ha * (1.0 + _ga * (to - 25.0) + _fb * (taDut - 25.0));
        to = sqrt(sqrt(sto / alpha + taK4)) - 273.15 - _hb;
    }
    objectC = (float)to;
}

bool Mlx90632Minimal::read(float& objectC, float& ambientC) {
    _error = Error::OK;
    uint8_t position;
    int16_t ram[9];
    if (!_acquire(position, ram)) return false;
    _compute(position, ram, objectC, ambientC);
    return true;
}

// ── Full ──────────────────────────────────────────────────────────────────

float Mlx90632Full::readObject() {
    float o, a;
    return read(o, a) ? o : NAN;
}

float Mlx90632Full::readAmbient() {
    float o, a;
    return read(o, a) ? a : NAN;
}

uint8_t Mlx90632Full::readRaw(int16_t* out) {
    _error = Error::OK;
    return _ram(out);
}

bool Mlx90632Full::newData() {
    _error = Error::OK;
    uint16_t s;
    return _readWord(REG_STATUS, s) && (s & STAT_NEW_DATA);
}

bool Mlx90632Full::clearNewData() {
    _error = Error::OK;
    return _clearNewData();
}

uint8_t Mlx90632Full::cyclePosition() {
    _error = Error::OK;
    uint16_t s;
    return _readWord(REG_STATUS, s) ? (uint8_t)((s >> 2) & 0x1F) : 0;
}

bool Mlx90632Full::setEmissivity(float epsilon) {
    _error = Error::OK;
    if (!(epsilon >= 0.1f && epsilon <= 1.0f)) { _error = Error::INVALID_ARGUMENT; return false; }
    _emissivity = epsilon;
    return true;
}

bool Mlx90632Full::setMode(Mlx90632Mode mode) {
    _error = Error::OK;
    if ((uint8_t)mode > 3) { _error = Error::INVALID_ARGUMENT; return false; }
    uint16_t c;
    if (!_readWord(REG_CONTROL, c)) return false;
    return _writeWord(REG_CONTROL, (uint16_t)((c & ~CTRL_MODE) | ((uint16_t)mode << 1)));
}

bool Mlx90632Full::measureOnce(float& objectC, float& ambientC) {
    _error = Error::OK;
    uint8_t position = 0;
    int16_t ram[9];
    for (int i = 0; i < 2; i++) {
        uint16_t c;
        if (!_clearNewData()) return false;
        if (!_readWord(REG_CONTROL, c)) return false;
        if (!_writeWord(REG_CONTROL, (uint16_t)(c | CTRL_SOC))) return false;
        if (!_acquire(position, ram)) return false;
    }
    _compute(position, ram, objectC, ambientC);
    return true;
}

bool Mlx90632Full::setMeasurementType(bool extended) {
    _error = Error::OK;
    uint16_t c;
    if (!_readWord(REG_CONTROL, c)) return false;
    uint16_t mode = c & CTRL_MODE;
    if (!_writeWord(REG_I2C_CMD, CMD_RESET)) return false;
    periph_delay_ms(1);
    if (!_initDevice()) return false;
    uint16_t meas = extended ? MEAS_EXTENDED : 0;
    if (!_readWord(REG_CONTROL, c)) return false;
    if (!_writeWord(REG_CONTROL, (uint16_t)((c & ~(CTRL_MODE | CTRL_MEAS)) | (meas << 4)))) return false;
    if (!_readWord(REG_CONTROL, c)) return false;
    if (!_writeWord(REG_CONTROL, (uint16_t)((c & ~CTRL_MODE) | mode))) return false;
    _extended = extended;
    return true;
}

bool Mlx90632Full::_writeEeprom(uint16_t address, uint16_t value) {
    const uint16_t values[2] = {0x0000, value};
    for (uint16_t v : values) {
        if (!_writeWord(REG_I2C_CMD, CMD_EE_UNLOCK)) return false;
        if (!_writeWord(address, v)) return false;
        if (!_waitEeprom()) return false;
    }
    return true;
}

bool Mlx90632Full::setRefreshRate(float hertz, bool allowEepromWrite) {
    _error = Error::OK;
    int code = -1;
    for (int c = 0; c < 8; c++)
        if (fabs(0.5 * (1 << c) - hertz) < 1e-6) code = c;
    if (code < 0) { _error = Error::INVALID_ARGUMENT; return false; }
    if (!allowEepromWrite) { _error = Error::EEPROM_GUARD; return false; }
    uint16_t control;
    if (!_readWord(REG_CONTROL, control)) return false;
    if (!_writeWord(REG_CONTROL, (uint16_t)(control & ~CTRL_MODE))) return false;
    bool ok = true;
    const uint16_t addresses[2] = {EE_MEAS_1, EE_MEAS_2};
    for (uint16_t a : addresses) {
        uint16_t old;
        if (!_readWord(a, old)) { ok = false; break; }
        uint16_t nv = (uint16_t)((old & ~REFRESH_MASK) | (code << 8));
        if (nv != old && !_writeEeprom(a, nv)) { ok = false; break; }
    }
    Error saved = _error;
    bool restored = _writeWord(REG_CONTROL, control);
    if (!ok) { _error = saved; return false; }
    return restored;
}

float Mlx90632Full::getRefreshRate() {
    _error = Error::OK;
    uint16_t w;
    if (!_readWord(EE_MEAS_1, w)) return NAN;
    return 0.5f * (float)(1 << ((w & REFRESH_MASK) >> 8));
}

uint16_t Mlx90632Full::productCode() {
    _error = Error::OK;
    uint16_t v;
    return _readWord(EE_PRODUCT_CODE, v) ? v : 0;
}

bool Mlx90632Full::chipId(uint16_t id[3]) {
    _error = Error::OK;
    return _readWords(EE_ID0, id, 3);
}

bool Mlx90632Full::softReset() {
    _error = Error::OK;
    if (!_writeWord(REG_I2C_CMD, CMD_RESET)) return false;
    periph_delay_ms(1);
    return _initDevice();
}

uint16_t Mlx90632Full::readRegister(uint16_t address) {
    _error = Error::OK;
    uint16_t v;
    return _readWord(address, v) ? v : 0;
}

bool Mlx90632Full::writeRegister(uint16_t address, uint16_t value) {
    _error = Error::OK;
    if (address >= EE_FIRST && address <= EE_LAST) { _error = Error::PROTECTED; return false; }
    return _writeWord(address, value);
}
