#include "FXAS21002C.h"
#include <math.h>

#ifdef ARDUINO
#include <Arduino.h>
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
static inline void delay(unsigned long ms) { k_sleep(K_MSEC(ms)); }
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
static inline void delay(unsigned long ms) { vTaskDelay(pdMS_TO_TICKS(ms)); }
#elif __has_include(<stm32f4xx_hal.h>)
#include <stm32f4xx_hal.h>
static inline void delay(unsigned long ms) { HAL_Delay(ms); }
#elif __has_include(<pico/time.h>)
#include <pico/time.h>
static inline void delay(unsigned long ms) { sleep_ms(ms); }
#else
#include <unistd.h>
static inline void delay(unsigned long ms) { usleep(ms * 1000UL); }
#endif

namespace {
const float kDegToRad = 3.14159265358979f / 180.0f;

// CTRL_REG1.DR code order: 800, 400, 200, 100, 50, 25, 12.5 Hz.
const float ODR_HZ[7] = { 800.0f, 400.0f, 200.0f, 100.0f, 50.0f, 25.0f, 12.5f };
}  // namespace

// FXAS21002CMinimal

FXAS21002CMinimal::FXAS21002CMinimal(RegisterConnection& connection) : _conn(connection) {
    init();
}

uint8_t FXAS21002CMinimal::_readReg(uint8_t reg) {
    uint8_t value = 0;
    _conn.read(reg, &value, 1);
    return value;
}

void FXAS21002CMinimal::_writeReg(uint8_t reg, uint8_t value) {
    _conn.write(reg, &value, 1);
}

void FXAS21002CMinimal::_modify(uint8_t reg, uint8_t mask, uint8_t value) {
    uint8_t cur = _readReg(reg);
    _writeReg(reg, (uint8_t)((cur & ~mask) | (value & mask)));
}

bool FXAS21002CMinimal::init() {
    _found = false;
    if (_readReg(REG_WHO_AM_I) != WHO_AM_I_VALUE) return false;
    _found = true;
    _fullScale = 250;
    _doubleRange = false;
    _odr = 100.0f;
    // CTRL_REG0/1 may only change in Standby: write the defaults there, then go Active.
    _writeReg(REG_CTRL_REG0, CTRL_REG0_DEFAULT);
    _writeReg(REG_CTRL_REG1, CTRL_REG1_DEFAULT);
    _writeReg(REG_CTRL_REG1, CTRL_REG1_DEFAULT | ACTIVE);
    delay(70);
    return true;
}

void FXAS21002CMinimal::_readCounts(int16_t& x, int16_t& y, int16_t& z) {
    uint8_t d[6];
    _conn.read(REG_OUT_X_MSB, d, 6);
    x = (int16_t)(((uint16_t)d[0] << 8) | d[1]);
    y = (int16_t)(((uint16_t)d[2] << 8) | d[3]);
    z = (int16_t)(((uint16_t)d[4] << 8) | d[5]);
}

float FXAS21002CMinimal::_sensitivityMdps() const {
    float base;
    switch (_fullScale) {
        case 250:  base = 7.8125f; break;
        case 500:  base = 15.625f; break;
        case 1000: base = 31.25f; break;
        default:   base = 62.5f; break;
    }
    return _doubleRange ? base * 2.0f : base;
}

uint32_t FXAS21002CMinimal::_activeWaitMs(bool fromReady) const {
    return (uint32_t)ceilf(1000.0f / _odr + (fromReady ? 5.0f : 60.0f));
}

void FXAS21002CMinimal::gyro(float& x, float& y, float& z) {
    int16_t rx, ry, rz;
    _readCounts(rx, ry, rz);
    float scale = _sensitivityMdps() * 1e-3f * kDegToRad;
    x = rx * scale;
    y = ry * scale;
    z = rz * scale;
}

// FXAS21002CFull

FXAS21002CFull* FXAS21002CFull::_activeInstance = nullptr;

FXAS21002CFull::FXAS21002CFull(RegisterConnection& connection) : FXAS21002CMinimal(connection) {}

uint8_t FXAS21002CFull::_enterStandby() {
    uint8_t ctrl1 = _readReg(REG_CTRL_REG1);
    uint8_t prev = ctrl1 & MODE_MASK;
    if (prev) _writeReg(REG_CTRL_REG1, (uint8_t)(ctrl1 & ~MODE_MASK));
    return prev;
}

void FXAS21002CFull::_restore(uint8_t prev) {
    if (!prev) return;
    uint8_t ctrl1 = _readReg(REG_CTRL_REG1);
    _writeReg(REG_CTRL_REG1, (uint8_t)((ctrl1 & ~MODE_MASK) | prev));
    delay((prev & ACTIVE) ? _activeWaitMs(false) : 5);
}

bool FXAS21002CFull::configure(float odrHz, uint16_t fullScaleDps, uint8_t bandwidth, bool doubleRange) {
    int dr = -1;
    for (int i = 0; i < 7; i++) {
        if (fabsf(ODR_HZ[i] - odrHz) < 0.01f) dr = i;
    }
    uint8_t fs;
    switch (fullScaleDps) {
        case 250:  fs = 3; break;
        case 500:  fs = 2; break;
        case 1000: fs = 1; break;
        case 2000: fs = 0; break;
        default:   return false;
    }
    if (dr < 0 || bandwidth > 2) return false;
    uint8_t prev = _enterStandby();
    _modify(REG_CTRL_REG0, 0xC3, (uint8_t)((bandwidth << 6) | fs));
    _modify(REG_CTRL_REG3, 0x01, doubleRange ? 1 : 0);
    _modify(REG_CTRL_REG1, 0x1C, (uint8_t)(dr << 2));
    _fullScale = fullScaleDps;
    _doubleRange = doubleRange;
    _odr = ODR_HZ[dr];
    _restore(prev);
    return true;
}

bool FXAS21002CFull::setMode(uint8_t mode) {
    uint8_t bits;
    switch (mode) {
        case MODE_STANDBY: bits = 0; break;
        case MODE_READY:   bits = READY; break;
        case MODE_ACTIVE:  bits = ACTIVE; break;
        default:           return false;
    }
    uint8_t ctrl1 = _readReg(REG_CTRL_REG1);
    uint8_t was = ctrl1 & MODE_MASK;
    _writeReg(REG_CTRL_REG1, (uint8_t)((ctrl1 & ~MODE_MASK) | bits));
    if (bits & ACTIVE) {
        delay(_activeWaitMs((was & READY) && !(was & ACTIVE)));
    } else if (bits) {
        delay(5);
    }
    return true;
}

void FXAS21002CFull::reset() {
    _writeReg(REG_CTRL_REG1, 0x40);  // RST; the chip does not ACK, the error is ignored
    for (int i = 0; i < 20; i++) {
        delay(5);
        if (_readReg(REG_WHO_AM_I) == WHO_AM_I_VALUE) break;
    }
    _fullScale = 250;
    _doubleRange = false;
    _odr = 100.0f;
    _writeReg(REG_CTRL_REG0, CTRL_REG0_DEFAULT);
    _writeReg(REG_CTRL_REG1, CTRL_REG1_DEFAULT);
}

uint8_t FXAS21002CFull::whoAmI() { return _readReg(REG_WHO_AM_I); }

void FXAS21002CFull::gyroRaw(int16_t& x, int16_t& y, int16_t& z) { _readCounts(x, y, z); }

void FXAS21002CFull::gyroDps(float& x, float& y, float& z) {
    int16_t rx, ry, rz;
    _readCounts(rx, ry, rz);
    float s = _sensitivityMdps() * 1e-3f;
    x = rx * s;
    y = ry * s;
    z = rz * s;
}

int8_t FXAS21002CFull::temperature() { return (int8_t)_readReg(REG_TEMP); }

bool FXAS21002CFull::dataReady() { return (_readReg(REG_DR_STATUS) & 0x08) != 0; }

uint8_t FXAS21002CFull::readStatus() { return _readReg(REG_DR_STATUS); }

void FXAS21002CFull::selfTest(int16_t& dx, int16_t& dy, int16_t& dz) {
    uint8_t wasMode = _enterStandby();
    uint8_t reg0 = _readReg(REG_CTRL_REG0);
    uint8_t reg3 = _readReg(REG_CTRL_REG3);
    uint8_t base = (uint8_t)(_readReg(REG_CTRL_REG1) & ~MODE_MASK & ~0x20);
    _writeReg(REG_CTRL_REG0, reg0 & 0xFC);
    _writeReg(REG_CTRL_REG3, reg3 & 0xFE);
    int16_t s[2][3];
    const uint8_t st[2] = { 0x00, 0x20 };
    for (int i = 0; i < 2; i++) {
        _writeReg(REG_CTRL_REG1, base | st[i]);
        _writeReg(REG_CTRL_REG1, base | st[i] | ACTIVE);
        delay(_activeWaitMs(false));
        _readCounts(s[i][0], s[i][1], s[i][2]);
        _writeReg(REG_CTRL_REG1, base | st[i]);
    }
    _writeReg(REG_CTRL_REG1, base);
    _writeReg(REG_CTRL_REG0, reg0);
    _writeReg(REG_CTRL_REG3, reg3);
    _restore(wasMode);
    dx = (int16_t)(s[1][0] - s[0][0]);
    dy = (int16_t)(s[1][1] - s[0][1]);
    dz = (int16_t)(s[1][2] - s[0][2]);
}

bool FXAS21002CFull::setHighPass(bool enable, uint8_t cutoff) {
    if (cutoff > 3) return false;
    uint8_t prev = _enterStandby();
    _modify(REG_CTRL_REG0, 0x1C, (uint8_t)((cutoff << 3) | (enable ? 0x04 : 0)));
    _restore(prev);
    return true;
}

bool FXAS21002CFull::setFifo(uint8_t mode, uint8_t watermark) {
    if (mode > FIFO_STOP || watermark > 32) return false;
    uint8_t prev = _enterStandby();
    // Stop mode may only be left via the disabled state.
    _writeReg(REG_F_SETUP, 0x00);
    if (mode != FIFO_OFF) _writeReg(REG_F_SETUP, (uint8_t)((mode << 6) | (watermark & 0x3F)));
    _restore(prev);
    return true;
}

uint8_t FXAS21002CFull::fifoCount() { return _readReg(REG_F_STATUS) & 0x3F; }

size_t FXAS21002CFull::readFifo(float* samples, size_t maxSamples) {
    size_t n = fifoCount();
    if (n > maxSamples) n = maxSamples;
    for (size_t i = 0; i < n; i++) gyro(samples[3 * i], samples[3 * i + 1], samples[3 * i + 2]);
    return n;
}

void FXAS21002CFull::setWrapToOne(bool enable) {
    uint8_t prev = _enterStandby();
    _modify(REG_CTRL_REG3, 0x08, enable ? 0x08 : 0);
    _restore(prev);
}

void FXAS21002CFull::setRateThreshold(float thresholdDps, uint8_t axes, uint8_t count, bool latch,
                                      bool clearOnBelow) {
    long ths = lroundf(fabsf(thresholdDps) / (256.0f * _sensitivityMdps() * 1e-3f)) - 1;
    if (ths < 0) ths = 0;
    if (ths > 127) ths = 127;
    uint8_t prev = _enterStandby();
    _writeReg(REG_RT_CFG, (uint8_t)((axes & 0x07) | (latch ? 0x08 : 0)));
    _writeReg(REG_RT_THS, (uint8_t)((clearOnBelow ? 0x80 : 0) | ths));
    _writeReg(REG_RT_COUNT, count);
    _restore(prev);
}

uint8_t FXAS21002CFull::readRateThreshold() { return _readReg(REG_RT_SRC); }

void FXAS21002CFull::setInterruptPin(bool activeHigh, bool openDrain) {
    _modify(REG_CTRL_REG2, 0x03, (uint8_t)((activeHigh ? 0x02 : 0) | (openDrain ? 0x01 : 0)));
}

bool FXAS21002CFull::_sourceBits(uint8_t source, uint8_t& enable, uint8_t& route) {
    switch (source) {
        case SOURCE_DATA_READY:     enable = 0x04; route = 0x08; return true;
        case SOURCE_RATE_THRESHOLD: enable = 0x10; route = 0x20; return true;
        case SOURCE_FIFO:           enable = 0x40; route = 0x80; return true;
        default:                    return false;
    }
}

bool FXAS21002CFull::enableInterrupt(uint8_t source, uint8_t pin) {
    uint8_t en, rt;
    if ((pin != 1 && pin != 2) || !_sourceBits(source, en, rt)) return false;
    _modify(REG_CTRL_REG2, en | rt, (uint8_t)(en | (pin == 1 ? rt : 0)));
    return true;
}

bool FXAS21002CFull::disableInterrupt(uint8_t source) {
    uint8_t en, rt;
    if (!_sourceBits(source, en, rt)) return false;
    _modify(REG_CTRL_REG2, en, 0);
    return true;
}

uint8_t FXAS21002CFull::pollInterrupt() { return _readReg(REG_INT_SRC_FLAG) & 0x07; }

void FXAS21002CFull::onInterrupt(void (*callback)(uint8_t status), uint8_t pin, InputPin* intPin) {
    if (pin != 1 && pin != 2) return;
    _callback = callback;
    InputPin* usePin = intPin ? intPin : _conn.intPin();
    _intPinUsed = usePin;
    if (!usePin) return;
    _activeInstance = this;
    bool activeHigh = (_readReg(REG_CTRL_REG2) & 0x02) != 0;
    usePin->onEdge(&FXAS21002CFull::_edgeTrampoline, activeHigh ? InputPin::kRising : InputPin::kFalling);
}

void FXAS21002CFull::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&FXAS21002CFull::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
}

void FXAS21002CFull::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void FXAS21002CFull::_handleEdge() {
    uint8_t status = pollInterrupt();
    if (status && _callback) _callback(status);
}
