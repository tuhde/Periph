#include "Mlx90640.h"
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

static const uint16_t RAM_BASE = 0x0400;
static const uint16_t AUX_BASE = 0x0700;   // 64 auxiliary words 0x0700-0x073F
static const uint16_t EE_BASE = 0x2400;
static const uint16_t EE_LAST = 0x273F;
static const uint16_t EE_I2C_ADDRESS = 0x240F;
static const uint16_t REG_STATUS = 0x8000;
static const uint16_t REG_CONTROL1 = 0x800D;

static const uint16_t STAT_START = 0x0020;
static const uint16_t STAT_NEW_DATA = 0x0008;
static const uint16_t STAT_SUBPAGE = 0x0007;
static const uint16_t CTRL_CHESS = 0x1000;
static const uint16_t CTRL_RES_MASK = 0x0C00;
static const uint16_t CTRL_RATE_MASK = 0x0380;
static const uint16_t CTRL_SELECT_MASK = 0x0070;
static const uint16_t CTRL_REPEAT = 0x0008;
static const uint16_t CTRL_SUBPAGES = 0x0001;

static const uint8_t ROWS = 24;
static const uint8_t COLUMNS = 32;
static const size_t CHUNK_WORDS = 8;  // 16 bytes per burst (fits AVR's 32-byte Wire buffer)
static const unsigned POLL_MS = 5;
static const unsigned STARTUP_MS = 80;
static const unsigned EEPROM_WRITE_MS = 5;
static const double TA_SHIFT = 8.0;

// Aux word indices relative to 0x0700.
static const uint8_t AUX_VBE = 0x00;
static const uint8_t AUX_CP0 = 0x08;
static const uint8_t AUX_GAIN = 0x0A;
static const uint8_t AUX_PTAT = 0x20;
static const uint8_t AUX_CP1 = 0x28;
static const uint8_t AUX_VDD = 0x2A;

static int sbits(uint16_t value, uint8_t bits) {
    int v = value & ((1u << bits) - 1);
    return v >= (1 << (bits - 1)) ? v - (1 << bits) : v;
}

static double root4(double x) { return x >= 0 ? sqrt(sqrt(x)) : NAN; }

// ── Minimal ───────────────────────────────────────────────────────────────

void Mlx90640Minimal::_delay(uint32_t ms) { periph_delay_ms(ms); }

bool Mlx90640Minimal::_readWords(uint16_t address, uint16_t* words, size_t count) {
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

bool Mlx90640Minimal::_writeWord(uint16_t address, uint16_t value) {
    uint8_t data[2] = {(uint8_t)(value >> 8), (uint8_t)(value & 0xFF)};
    _connection.write((uint32_t)address, data, 2);
    if (!_connection.ok()) { _error = Error::BUS; return false; }
    return true;
}

bool Mlx90640Minimal::_periodMs(uint32_t& period) {
    uint16_t c;
    if (!_readWord(REG_CONTROL1, c)) return false;
    period = 2000u >> ((c & CTRL_RATE_MASK) >> 7);
    if (period == 0) period = 1;
    return true;
}

bool Mlx90640Minimal::init() {
    _error = Error::OK;
    uint32_t period;
    if (!_periodMs(period)) return false;
    _delay(STARTUP_MS + period);
    if (!_readWords(EE_BASE, _ee, 832)) return false;
    _extract();
    return true;
}

void Mlx90640Minimal::_extract() {
    const uint16_t* ee = _ee;
    _kVdd = sbits(ee[0x33] >> 8, 8) * 32.0;
    _vdd25 = ((int)(ee[0x33] & 0xFF) - 256) * 32.0 - 8192.0;
    _kvPtat = sbits(ee[0x32] >> 10, 6) / 4096.0;
    _ktPtat = sbits(ee[0x32], 10) / 8.0;
    _vPtat25 = (int16_t)ee[0x31];
    _alphaPtat = (ee[0x10] >> 12) / 4.0 + 8.0;
    _gainEe = (int16_t)ee[0x30];
    _tgc = sbits(ee[0x3C], 8) / 32.0;
    _resEe = (ee[0x38] >> 12) & 0x3;
    _ksTa = sbits(ee[0x3C] >> 8, 8) / 8192.0;
    int step = ((ee[0x3F] >> 12) & 0x3) * 10;
    int ct3 = ((ee[0x3F] >> 4) & 0xF) * step;
    int ct4 = ct3 + ((ee[0x3F] >> 8) & 0xF) * step;
    _ct[0] = -40; _ct[1] = 0; _ct[2] = ct3; _ct[3] = ct4;
    double scale = ldexp(1.0, (ee[0x3F] & 0xF) + 8);
    _ksTo[0] = sbits(ee[0x3D], 8) / scale;
    _ksTo[1] = sbits(ee[0x3D] >> 8, 8) / scale;
    _ksTo[2] = sbits(ee[0x3E], 8) / scale;
    _ksTo[3] = sbits(ee[0x3E] >> 8, 8) / scale;
    _alphaCorr[0] = 1.0 / (1.0 + _ksTo[0] * 40.0);
    _alphaCorr[1] = 1.0;
    _alphaCorr[2] = 1.0 + _ksTo[1] * ct3;
    _alphaCorr[3] = _alphaCorr[2] * (1.0 + _ksTo[2] * (ct4 - ct3));
    double a0 = sbits(ee[0x39], 10) / ldexp(1.0, (ee[0x20] >> 12) + 27);
    _alphaCp[0] = a0;
    _alphaCp[1] = a0 * (1.0 + sbits(ee[0x39] >> 10, 6) / 128.0);
    int off0 = sbits(ee[0x3A], 10);
    _offsetCp[0] = off0;
    _offsetCp[1] = off0 + sbits(ee[0x3A] >> 10, 6);
    int kta1 = ((ee[0x38] >> 4) & 0xF) + 8;
    int kvs = (ee[0x38] >> 8) & 0xF;
    _ktaCp = sbits(ee[0x3B], 8) / ldexp(1.0, kta1);
    _kvCp = sbits(ee[0x3B] >> 8, 8) / ldexp(1.0, kvs);
    _calChess = (ee[0x0A] & 0x0800) == 0;
    _ilChess[0] = sbits(ee[0x35], 6) / 16.0;
    _ilChess[1] = sbits(ee[0x35] >> 6, 5) / 2.0;
    _ilChess[2] = sbits(ee[0x35] >> 11, 5) / 8.0;
    for (uint8_t i = 0; i < ROWS; i++) {
        uint8_t sh = 4 * (i % 4);
        _occRow[i] = (int8_t)sbits(ee[0x12 + i / 4] >> sh, 4);
        _accRow[i] = (int8_t)sbits(ee[0x22 + i / 4] >> sh, 4);
    }
    for (uint8_t j = 0; j < COLUMNS; j++) {
        uint8_t sh = 4 * (j % 4);
        _occCol[j] = (int8_t)sbits(ee[0x18 + j / 4] >> sh, 4);
        _accCol[j] = (int8_t)sbits(ee[0x28 + j / 4] >> sh, 4);
    }
    _occScales[0] = (ee[0x10] >> 8) & 0xF; _occScales[1] = (ee[0x10] >> 4) & 0xF; _occScales[2] = ee[0x10] & 0xF;
    _accScales[0] = (ee[0x20] >> 8) & 0xF; _accScales[1] = (ee[0x20] >> 4) & 0xF; _accScales[2] = ee[0x20] & 0xF;
    _offsetRef = (int16_t)ee[0x11];
    _alphaRef = ee[0x21];
    _alphaDiv = ldexp(1.0, (ee[0x20] >> 12) + 30);
    _ktaRc[0] = (int8_t)sbits(ee[0x36] >> 8, 8);
    _ktaRc[1] = (int8_t)sbits(ee[0x37] >> 8, 8);
    _ktaRc[2] = (int8_t)sbits(ee[0x36], 8);
    _ktaRc[3] = (int8_t)sbits(ee[0x37], 8);
    _ktaScale1 = ldexp(1.0, kta1);
    _ktaScale2 = ee[0x38] & 0xF;
    _kvT[0] = (int8_t)sbits(ee[0x34] >> 12, 4);
    _kvT[1] = (int8_t)sbits(ee[0x34] >> 4, 4);
    _kvT[2] = (int8_t)sbits(ee[0x34] >> 8, 4);
    _kvT[3] = (int8_t)sbits(ee[0x34], 4);
    _kvScale = ldexp(1.0, kvs);
}

void Mlx90640Minimal::_pixelParams(uint16_t p, double& offset, double& alpha, double& kta, double& kv) const {
    uint16_t w = _ee[0x40 + p];
    uint8_t i = p / COLUMNS, j = p % COLUMNS;
    offset = (double)(_offsetRef + (int32_t)_occRow[i] * (1L << _occScales[0]) + (int32_t)_occCol[j] * (1L << _occScales[1])
                      + (int32_t)sbits(w >> 10, 6) * (1L << _occScales[2]));
    alpha = (double)(_alphaRef + (int32_t)_accRow[i] * (1L << _accScales[0]) + (int32_t)_accCol[j] * (1L << _accScales[1])
                     + (int32_t)sbits(w >> 4, 6) * (1L << _accScales[2])) / _alphaDiv;
    uint8_t split = 2 * (i % 2) + (j % 2);
    kta = (_ktaRc[split] + (int32_t)sbits(w >> 1, 3) * (1L << _ktaScale2)) / _ktaScale1;
    kv = _kvT[split] / _kvScale;
}

bool Mlx90640Minimal::_waitNewData(uint16_t& status) {
    uint32_t period;
    if (!_periodMs(period)) return false;
    uint32_t timeout = 3 * period + 100;
    for (uint32_t waited = 0;; waited += POLL_MS) {
        if (!_readWord(REG_STATUS, status)) return false;
        if (status & STAT_NEW_DATA) return true;
        if (waited >= timeout) { _error = Error::TIMEOUT; return false; }
        _delay(POLL_MS);
    }
}

bool Mlx90640Minimal::_clearNewData() {
    uint16_t s;
    if (!_readWord(REG_STATUS, s)) return false;
    return _writeWord(REG_STATUS, s & (uint16_t)~(STAT_NEW_DATA | STAT_START));
}

bool Mlx90640Minimal::_vddTa(const int16_t* aux, uint16_t control, double& vdd, double& ta) const {
    double resCorr = ldexp(1.0, _resEe) / ldexp(1.0, (control & CTRL_RES_MASK) >> 10);
    vdd = (resCorr * aux[AUX_VDD] - _vdd25) / _kVdd + 3.3;
    double ptat = aux[AUX_PTAT];
    double ptatArt = ptat / (ptat * _alphaPtat + aux[AUX_VBE]) * 262144.0;
    ta = (ptatArt / (1.0 + _kvPtat * (vdd - 3.3)) - _vPtat25) / _ktPtat + 25.0;
    return true;
}

int Mlx90640Minimal::_subpage(float* frame, uint16_t only) {
    uint16_t status, control, words[64];
    int16_t aux[64];
    if (!_waitNewData(status)) return -1;
    if (!_readWord(REG_CONTROL1, control)) return -1;
    if (!_readWords(AUX_BASE, words, 64)) return -1;
    for (uint8_t k = 0; k < 64; k++) aux[k] = (int16_t)words[k];
    int subpage = status & STAT_SUBPAGE;

    double vdd, ta;
    _vddTa(aux, control, vdd, ta);
    double dta = ta - 25.0, dvdd = vdd - 3.3;
    double gain = _gainEe / aux[AUX_GAIN];
    bool chess = (control & CTRL_CHESS) != 0;
    bool sameMode = chess == _calChess;
    double cpScale = (1.0 + _ktaCp * dta) * (1.0 + _kvCp * dvdd);
    double cp[2] = {aux[AUX_CP0] * gain - _offsetCp[0] * cpScale,
                    aux[AUX_CP1] * gain - (_offsetCp[1] + (sameMode ? 0.0 : _ilChess[0])) * cpScale};
    double tr = _trSet ? _tr : ta - TA_SHIFT;
    double ta4 = pow(ta + 273.15, 4), tr4 = pow(tr + 273.15, 4);
    double taTr = tr4 - (tr4 - ta4) / _emissivity;
    double ksTa = 1.0 + _ksTa * dta;
    double ks2 = _ksTo[1];

    uint16_t first = only < PIXELS ? only : 0;
    uint16_t last = only < PIXELS ? only + 1 : PIXELS;
    uint16_t chunk[CHUNK_WORDS];
    for (uint16_t base = first; base < last; base += CHUNK_WORDS) {
        uint16_t n = (uint16_t)(last - base) < CHUNK_WORDS ? (uint16_t)(last - base) : (uint16_t)CHUNK_WORDS;
        if (!_readWords(RAM_BASE + base, chunk, n)) return -1;
        for (uint16_t k = 0; k < n; k++) {
            uint16_t p = base + k;
            int il = (p / COLUMNS) % 2;
            int pattern = chess ? (il ^ (p % 2)) : il;
            if (pattern != subpage) continue;
            float& out = only < PIXELS ? frame[0] : frame[p];
            if (_ee[0x40 + p] == 0) { out = NAN; continue; }
            double offset, alpha, kta, kv;
            _pixelParams(p, offset, alpha, kta, kv);
            double ir = (int16_t)chunk[k] * gain - offset * (1.0 + kta * dta) * (1.0 + kv * dvdd);
            if (!sameMode) {
                int conv = ((p + 2) / 4 - (p + 3) / 4 + (p + 1) / 4 - p / 4) * (1 - 2 * il);
                ir += _ilChess[2] * (2 * il - 1) - _ilChess[1] * conv;
            }
            ir = ir / _emissivity - _tgc * cp[pattern];
            double a = (alpha - _tgc * _alphaCp[pattern]) * ksTa;
            double sx = ks2 * root4(a * a * a * ir + a * a * a * a * taTr);
            double to = root4(ir / (a * (1.0 - ks2 * 273.15) + sx) + taTr) - 273.15;
            if (to < 0.0 || to >= _ct[2]) {
                int r = to < 0.0 ? 0 : (to < _ct[3] ? 2 : 3);
                to = root4(ir / (a * _alphaCorr[r] * (1.0 + _ksTo[r] * (to - _ct[r]))) + taTr) - 273.15;
            }
            out = (float)to;
        }
    }
    if (!_clearNewData()) return -1;
    return subpage;
}

void Mlx90640Minimal::_correctFrame(float* frame) const {
    static const int8_t OFF[4][2] = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
    for (uint16_t p = 0; p < PIXELS; p++) {
        if (!_isBad(p)) continue;
        int i = p / COLUMNS, j = p % COLUMNS;
        double sum = 0;
        int n = 0;
        for (uint8_t k = 0; k < 4; k++) {
            int r = i + OFF[k][0], c = j + OFF[k][1];
            if (r < 0 || r >= ROWS || c < 0 || c >= COLUMNS) continue;
            uint16_t q = r * COLUMNS + c;
            if (_isBad(q) || isnan(frame[q])) continue;
            sum += frame[q];
            n++;
        }
        frame[p] = n ? (float)(sum / n) : NAN;
    }
}

bool Mlx90640Minimal::readFrame(float* frame) {
    _error = Error::OK;
    for (uint16_t p = 0; p < PIXELS; p++) frame[p] = NAN;
    for (uint8_t k = 0; k < 2; k++) {
        if (_subpage(frame) < 0) return false;
    }
    if (_correct) _correctFrame(frame);
    _lastFrame = frame;
    return true;
}

float Mlx90640Minimal::readAmbient() {
    _error = Error::OK;
    uint16_t status, control, words[64];
    int16_t aux[64];
    if (!_waitNewData(status)) return NAN;
    if (!_readWord(REG_CONTROL1, control)) return NAN;
    if (!_readWords(AUX_BASE, words, 64)) return NAN;
    if (!_clearNewData()) return NAN;
    for (uint8_t k = 0; k < 64; k++) aux[k] = (int16_t)words[k];
    double vdd, ta;
    _vddTa(aux, control, vdd, ta);
    return (float)ta;
}

// ── Full ──────────────────────────────────────────────────────────────────

int Mlx90640Full::readSubpage(float* values) {
    _error = Error::OK;
    for (uint16_t p = 0; p < PIXELS; p++) values[p] = NAN;
    return _subpage(values);
}

float Mlx90640Full::readPixel(uint8_t row, uint8_t column) {
    _error = Error::OK;
    if (row >= ROWS || column >= COLUMNS) { _error = Error::INVALID_ARGUMENT; return NAN; }
    uint16_t p = row * COLUMNS + column;
    if (_lastFrame) return _lastFrame[p];
    float value = NAN;
    for (uint8_t k = 0; k < 2; k++) {
        if (_subpage(&value, p) < 0) return NAN;
        if (!isnan(value) || _ee[0x40 + p] == 0) break;
    }
    return value;
}

bool Mlx90640Full::readRaw(int16_t* out) {
    _error = Error::OK;
    if (!_readWords(RAM_BASE, (uint16_t*)out, RAM_WORDS)) return false;
    return true;
}

bool Mlx90640Full::dataReady() {
    _error = Error::OK;
    uint16_t s;
    return _readWord(REG_STATUS, s) && (s & STAT_NEW_DATA);
}

bool Mlx90640Full::clearDataReady() {
    _error = Error::OK;
    return _clearNewData();
}

bool Mlx90640Full::_updateControl(uint16_t mask, uint16_t value) {
    uint16_t c;
    if (!_readWord(REG_CONTROL1, c)) return false;
    return _writeWord(REG_CONTROL1, (uint16_t)((c & ~mask) | value));
}

bool Mlx90640Full::setRefreshRate(float hertz) {
    _error = Error::OK;
    for (uint8_t c = 0; c < 8; c++) {
        if (fabs(0.5 * (1 << c) - hertz) < 1e-6) return _updateControl(CTRL_RATE_MASK, (uint16_t)(c << 7));
    }
    _error = Error::INVALID_ARGUMENT;
    return false;
}

float Mlx90640Full::getRefreshRate() {
    _error = Error::OK;
    uint16_t c;
    if (!_readWord(REG_CONTROL1, c)) return NAN;
    return 0.5f * (float)(1 << ((c & CTRL_RATE_MASK) >> 7));
}

bool Mlx90640Full::setResolution(uint8_t bits) {
    _error = Error::OK;
    if (bits < 16 || bits > 19) { _error = Error::INVALID_ARGUMENT; return false; }
    return _updateControl(CTRL_RES_MASK, (uint16_t)((bits - 16) << 10));
}

uint8_t Mlx90640Full::getResolution() {
    _error = Error::OK;
    uint16_t c;
    if (!_readWord(REG_CONTROL1, c)) return 0;
    return 16 + ((c & CTRL_RES_MASK) >> 10);
}

bool Mlx90640Full::setChessMode(bool chess) {
    _error = Error::OK;
    return _updateControl(CTRL_CHESS, chess ? CTRL_CHESS : 0);
}

bool Mlx90640Full::setSubpageMode(Mlx90640SubpageMode mode) {
    _error = Error::OK;
    uint16_t v = CTRL_SUBPAGES;
    switch (mode) {
        case Mlx90640SubpageMode::ALTERNATE: break;
        case Mlx90640SubpageMode::SUBPAGE0: v |= CTRL_REPEAT; break;
        case Mlx90640SubpageMode::SUBPAGE1: v |= CTRL_REPEAT | (1 << 4); break;
        default: _error = Error::INVALID_ARGUMENT; return false;
    }
    return _updateControl(CTRL_SUBPAGES | CTRL_REPEAT | CTRL_SELECT_MASK, v);
}

bool Mlx90640Full::setEmissivity(float epsilon) {
    _error = Error::OK;
    if (!(epsilon >= 0.1f && epsilon <= 1.0f)) { _error = Error::INVALID_ARGUMENT; return false; }
    _emissivity = epsilon;
    return true;
}

void Mlx90640Full::setReflectedTemperature(float celsius) {
    _error = Error::OK;
    _trSet = !isnan(celsius);
    _tr = celsius;
}

bool Mlx90640Full::stepMeasurement() {
    _error = Error::OK;
    uint16_t s;
    if (!_readWord(REG_STATUS, s)) return false;
    return _writeWord(REG_STATUS, (uint16_t)((s | STAT_START) & ~STAT_NEW_DATA));
}

uint16_t Mlx90640Full::badPixels(uint16_t* out, uint16_t capacity) const {
    uint16_t n = 0;
    for (uint16_t p = 0; p < PIXELS; p++) {
        if (!_isBad(p)) continue;
        if (n < capacity) out[n] = p;
        n++;
    }
    return n;
}

bool Mlx90640Full::setI2cAddress(uint8_t address, bool allowEepromWrite) {
    _error = Error::OK;
    if (address < 0x01 || address > 0x7F) { _error = Error::INVALID_ARGUMENT; return false; }
    if (!allowEepromWrite) { _error = Error::EEPROM_GUARD; return false; }
    uint16_t old;
    if (!_readWord(EE_I2C_ADDRESS, old)) return false;
    if (!_writeWord(EE_I2C_ADDRESS, 0x0000)) return false;
    _delay(EEPROM_WRITE_MS);
    if (!_writeWord(EE_I2C_ADDRESS, (uint16_t)((old & 0xFF00) | address))) return false;
    _delay(EEPROM_WRITE_MS);
    return true;
}

uint16_t Mlx90640Full::readRegister(uint16_t address) {
    _error = Error::OK;
    uint16_t v = 0;
    _readWord(address, v);
    return v;
}

bool Mlx90640Full::writeRegister(uint16_t address, uint16_t value) {
    _error = Error::OK;
    if (address >= EE_BASE && address <= EE_LAST) { _error = Error::PROTECTED; return false; }
    return _writeWord(address, value);
}
