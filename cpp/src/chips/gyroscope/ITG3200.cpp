#include "ITG3200.h"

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
const float SENSITIVITY = 14.375f;   // LSB per °/s
const uint8_t FS_SEL = 0x18;         // ±2000 °/s, must always be written
const uint8_t PWR_PLL_X = 0x01;
const uint8_t PWR_RESET = 0x80;
const uint8_t PWR_SLEEP = 0x40;
const uint8_t PWR_STBY_MASK = 0x38;
const uint8_t PWR_CLK_MASK = 0x07;
const uint8_t INT_ENABLE_MASK = 0x05;
const uint8_t INT_PIN_MASK = 0xF0;
const uint8_t DEFAULT_DIV = 7;
const uint16_t BANDWIDTHS[7] = { 256, 188, 98, 42, 20, 10, 5 };

float temperatureOf(int16_t raw) { return 35.0f + ((float)raw + 13200.0f) / 280.0f; }
}  // namespace

// ITG3200Minimal

ITG3200Minimal::ITG3200Minimal(RegisterConnection& connection) : _connection(connection) {}

void ITG3200Minimal::_applyDefaults() {
    _dlpf = 0;
    _div = DEFAULT_DIV;
    _intCfg = 0;
    _pwr = PWR_PLL_X;
    uint8_t v = FS_SEL | _dlpf;
    _connection.write(REG_DLPF_FS, &v, 1);
    _connection.write(REG_SMPLRT_DIV, &_div, 1);
    _connection.write(REG_PWR_MGM, &_pwr, 1);
    delay(1);  // PLL settling
}

void ITG3200Minimal::init() { _applyDefaults(); }

void ITG3200Minimal::_readCounts(uint8_t reg, int16_t* out, uint8_t words) {
    uint8_t buf[8];
    _connection.read(reg, buf, (size_t)words * 2);
    for (uint8_t i = 0; i < words; ++i) out[i] = (int16_t)((buf[2 * i] << 8) | buf[2 * i + 1]);
}

void ITG3200Minimal::readGyro(float& x, float& y, float& z) {
    int16_t c[3];
    _readCounts(REG_GYRO_XOUT_H, c, 3);
    x = (float)c[0] / SENSITIVITY - _offset[0];
    y = (float)c[1] / SENSITIVITY - _offset[1];
    z = (float)c[2] / SENSITIVITY - _offset[2];
}

// ITG3200Full

ITG3200Full* ITG3200Full::_activeInstance = nullptr;

ITG3200Full::ITG3200Full(RegisterConnection& connection) : ITG3200Minimal(connection) {}

float ITG3200Full::_internalRate() const { return _dlpf == 0 ? 8000.0f : 1000.0f; }

void ITG3200Full::_writePwr(uint8_t clear, uint8_t set) {
    _pwr = (uint8_t)((_pwr & ~clear) | set);
    _connection.write(REG_PWR_MGM, &_pwr, 1);
}

void ITG3200Full::_writeIntCfg(uint8_t clear, uint8_t set) {
    _intCfg = (uint8_t)((_intCfg & ~clear) | set);
    _connection.write(REG_INT_CFG, &_intCfg, 1);
}

void ITG3200Full::readRaw(int16_t& x, int16_t& y, int16_t& z) {
    int16_t c[3];
    _readCounts(REG_GYRO_XOUT_H, c, 3);
    x = c[0]; y = c[1]; z = c[2];
}

float ITG3200Full::readTemperature() {
    int16_t raw;
    _readCounts(REG_TEMP_OUT_H, &raw, 1);
    return temperatureOf(raw);
}

void ITG3200Full::readAll(float& temperatureC, float& x, float& y, float& z) {
    int16_t c[4];
    _readCounts(REG_TEMP_OUT_H, c, 4);
    temperatureC = temperatureOf(c[0]);
    x = (float)c[1] / SENSITIVITY - _offset[0];
    y = (float)c[2] / SENSITIVITY - _offset[1];
    z = (float)c[3] / SENSITIVITY - _offset[2];
}

bool ITG3200Full::setSampleRate(float hz) {
    if (!(hz > 0.0f)) return false;
    float d = _internalRate() / hz;
    long div = (long)(d + 0.5f) - 1;
    if (div < 0 || div > 255) return false;
    _div = (uint8_t)div;
    _connection.write(REG_SMPLRT_DIV, &_div, 1);
    return true;
}

float ITG3200Full::getSampleRate() { return _internalRate() / (float)(_div + 1); }

bool ITG3200Full::setDlpf(uint16_t bandwidthHz) {
    uint8_t code = 255;
    for (uint8_t i = 0; i < 7; ++i) if (BANDWIDTHS[i] == bandwidthHz) code = i;
    if (code == 255) return false;
    float rate = getSampleRate();
    _dlpf = code;
    long div = (long)(_internalRate() / rate + 0.5f) - 1;
    if (div < 0) div = 0;
    if (div > 255) div = 255;
    _div = (uint8_t)div;
    uint8_t v = FS_SEL | _dlpf;
    _connection.write(REG_DLPF_FS, &v, 1);
    _connection.write(REG_SMPLRT_DIV, &_div, 1);
    return true;
}

bool ITG3200Full::setClockSource(uint8_t source) {
    if (source > 5) return false;
    _writePwr(PWR_CLK_MASK, source);
    delay(1);
    return true;
}

void ITG3200Full::setStandby(bool x, bool y, bool z) {
    _writePwr(PWR_STBY_MASK, (uint8_t)((x ? 0x20 : 0) | (y ? 0x10 : 0) | (z ? 0x08 : 0)));
}

void ITG3200Full::sleep() { _writePwr(0, PWR_SLEEP); }

void ITG3200Full::wake() { _writePwr(PWR_SLEEP, 0); }

void ITG3200Full::reset() {
    uint8_t v = PWR_RESET;
    _connection.write(REG_PWR_MGM, &v, 1);
    delay(50);
    _applyDefaults();
}

bool ITG3200Full::calibrate(uint16_t samples, float& x, float& y, float& z) {
    if (samples == 0) return false;
    unsigned long period = (unsigned long)(1000.0f / getSampleRate() + 0.5f);
    if (period < 1) period = 1;
    float sum[3] = { 0.0f, 0.0f, 0.0f };
    for (uint16_t i = 0; i < samples; ++i) {
        int16_t c[3];
        _readCounts(REG_GYRO_XOUT_H, c, 3);
        sum[0] += c[0]; sum[1] += c[1]; sum[2] += c[2];
        delay(period);
    }
    for (uint8_t i = 0; i < 3; ++i) _offset[i] = sum[i] / (float)samples / SENSITIVITY;
    x = _offset[0]; y = _offset[1]; z = _offset[2];
    return true;
}

void ITG3200Full::setOffset(float x, float y, float z) { _offset[0] = x; _offset[1] = y; _offset[2] = z; }

void ITG3200Full::getOffset(float& x, float& y, float& z) { x = _offset[0]; y = _offset[1]; z = _offset[2]; }

uint8_t ITG3200Full::whoAmI() {
    uint8_t v;
    _connection.read(REG_WHO_AM_I, &v, 1);
    return v;
}

void ITG3200Full::configureInterrupt(bool activeLow, bool openDrain, bool latch, bool anyReadClear) {
    _writeIntCfg(INT_PIN_MASK, (uint8_t)((activeLow ? 0x80 : 0) | (openDrain ? 0x40 : 0) |
                                         (latch ? 0x20 : 0) | (anyReadClear ? 0x10 : 0)));
}

bool ITG3200Full::enableInterrupt(uint8_t source) {
    if (source != SOURCE_DATA_READY && source != SOURCE_PLL_READY) return false;
    _writeIntCfg(0, source);
    return true;
}

bool ITG3200Full::disableInterrupt(uint8_t source) {
    if (source != SOURCE_DATA_READY && source != SOURCE_PLL_READY) return false;
    _writeIntCfg(source, 0);
    return true;
}

uint8_t ITG3200Full::pollInterrupt() {
    uint8_t v;
    _connection.read(REG_INT_STATUS, &v, 1);
    return v & INT_ENABLE_MASK;
}

void ITG3200Full::onInterrupt(void (*callback)(uint8_t status), InputPin* intPin) {
    _callback = callback;
    configureInterrupt(false, false, true, true);
    enableInterrupt(SOURCE_DATA_READY);
    InputPin* pin = intPin ? intPin : _connection.intPin();
    _intPinUsed = pin;
    if (!pin) return;
    _activeInstance = this;
    pin->onEdge(&ITG3200Full::_edgeTrampoline, InputPin::kRising);
}

void ITG3200Full::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&ITG3200Full::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
    _writeIntCfg(INT_ENABLE_MASK, 0);
}

void ITG3200Full::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void ITG3200Full::_handleEdge() {
    uint8_t status = pollInterrupt();
    if (status && _callback) _callback(status);
}
