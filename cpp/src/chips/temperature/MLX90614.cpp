#include "MLX90614.h"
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
static const uint8_t EE_TOMAX      = 0x00;
static const uint8_t EE_TOMIN      = 0x01;
static const uint8_t EE_EMISSIVITY = 0x04;
static const uint8_t EE_CONFIG1    = 0x05;
static const uint8_t EE_ADDRESS    = 0x0E;
static const uint8_t EE_ID         = 0x1C;

static const uint16_t CONFIG_DUAL   = 0x0040;
static const unsigned EEPROM_WAIT_MS = 10;
static const unsigned WAKE_LOW_MS    = 40;
static const unsigned WAKE_VALID_MS  = 250;

uint8_t MLX90614Minimal::crc8(const uint8_t* data, size_t len) {
    uint8_t crc = 0;
    for (size_t i = 0; i < len; i++) {
        crc ^= data[i];
        for (int b = 0; b < 8; b++) crc = (crc & 0x80) ? (uint8_t)((crc << 1) ^ 0x07) : (uint8_t)(crc << 1);
    }
    return crc;
}

MLX90614Minimal::MLX90614Minimal(RegisterConnection& connection, uint8_t address)
    : _connection(connection), _address(address & 0x7F) {}

bool MLX90614Minimal::_readWord(uint8_t command, uint16_t& value) {
    uint8_t b[3] = {0, 0, 0};
    _connection.read(command, b, 3);
    value = 0;
    if (!_connection.ok()) { _error = Error::BUS; return false; }
    const uint8_t saW = (uint8_t)(_address << 1);
    const uint8_t frame[5] = {saW, command, (uint8_t)(saW | 1), b[0], b[1]};
    if (crc8(frame, 5) != b[2]) {
        const uint8_t flags[4] = {(uint8_t)(saW | 1), command, b[0], b[1]};
        if (command != CMD_FLAGS || crc8(flags, 4) != b[2]) { _error = Error::PEC; return false; }
    }
    value = (uint16_t)(b[0] | (b[1] << 8));
    return true;
}

bool MLX90614Minimal::_writeWord(uint8_t command, uint16_t value) {
    const uint8_t lsb = (uint8_t)value, msb = (uint8_t)(value >> 8);
    const uint8_t frame[4] = {(uint8_t)(_address << 1), command, lsb, msb};
    const uint8_t data[3] = {lsb, msb, crc8(frame, 4)};
    _connection.write(command, data, 3);
    if (!_connection.ok()) { _error = Error::BUS; return false; }
    return true;
}

float MLX90614Minimal::_readTemperature(uint8_t ram) {
    _error = Error::OK;
    uint16_t w;
    if (!_readWord(CMD_RAM | ram, w)) return NAN;
    if (w & 0x8000) { _error = Error::ERROR_FLAG; return NAN; }
    return (float)(w * 0.02 - 273.15);
}

float MLX90614Minimal::readObjectTemperature() {
    return _readTemperature(RAM_TOBJ1);
}

MLX90614Full::MLX90614Full(RegisterConnection& connection, uint8_t address, OutputPin* wakePin)
    : MLX90614Minimal(connection, address), _wakePin(wakePin) {}

float MLX90614Full::readAmbientTemperature() {
    return _readTemperature(RAM_TA);
}

float MLX90614Full::readObject2Temperature() {
    const uint16_t config = getConfig();
    if (_error != Error::OK) return NAN;
    if (!(config & CONFIG_DUAL)) { _error = Error::SINGLE_ZONE; return NAN; }
    return _readTemperature(RAM_TOBJ2);
}

int32_t MLX90614Full::readRawIr(uint8_t channel) {
    _error = Error::OK;
    if (channel != 1 && channel != 2) { _error = Error::INVALID_ARGUMENT; return 0; }
    uint16_t w;
    if (!_readWord(CMD_RAM | (channel == 1 ? 0x04 : 0x05), w)) return 0;
    return (w & 0x8000) ? -(int32_t)(w & 0x7FFF) : (int32_t)w;
}

uint16_t MLX90614Full::readRam(uint8_t address) {
    _error = Error::OK;
    if (address > 0x1F) { _error = Error::INVALID_ARGUMENT; return 0; }
    uint16_t w;
    return _readWord(CMD_RAM | address, w) ? w : 0;
}

uint16_t MLX90614Full::readEeprom(uint8_t address) {
    _error = Error::OK;
    if (address > 0x1F) { _error = Error::INVALID_ARGUMENT; return 0; }
    uint16_t w;
    return _readWord(CMD_EEPROM | address, w) ? w : 0;
}

bool MLX90614Full::writeEeprom(uint8_t address, uint16_t value) {
    _error = Error::OK;
    if (address > 0x1F || address == 0x0F || address == 0x19 || address >= 0x1C) {
        _error = Error::PROTECTED;
        return false;
    }
    const uint8_t command = CMD_EEPROM | address;
    const uint16_t steps[2] = {0x0000, value};
    for (uint16_t v : steps) {
        if (!_writeWord(command, v)) return false;
        periph_delay_ms(EEPROM_WAIT_MS);
        uint16_t got;
        if (!_readWord(command, got)) return false;
        if (got != v) { _error = Error::EEPROM_VERIFY; return false; }
    }
    return true;
}

float MLX90614Full::getEmissivity() {
    const uint16_t w = readEeprom(EE_EMISSIVITY);
    return _error == Error::OK ? w / 65535.0f : NAN;
}

bool MLX90614Full::setEmissivity(float epsilon) {
    if (!(epsilon >= 0.1f && epsilon <= 1.0f)) { _error = Error::INVALID_ARGUMENT; return false; }
    return writeEeprom(EE_EMISSIVITY, (uint16_t)(65535.0 * epsilon + 0.5));
}

uint16_t MLX90614Full::getConfig() {
    return readEeprom(EE_CONFIG1);
}

bool MLX90614Full::setFilters(uint16_t fir, uint8_t iir) {
    uint16_t code;
    switch (fir) {
        case 128:  code = 4; break;
        case 256:  code = 5; break;
        case 512:  code = 6; break;
        case 1024: code = 7; break;
        default:   _error = Error::INVALID_ARGUMENT; return false;
    }
    if (iir > 7) { _error = Error::INVALID_ARGUMENT; return false; }
    const uint16_t config = getConfig();
    if (_error != Error::OK) return false;
    return writeEeprom(EE_CONFIG1, (uint16_t)((config & ~0x0707) | (code << 8) | iir));
}

bool MLX90614Full::setGain(uint8_t code) {
    if (code > 7) { _error = Error::INVALID_ARGUMENT; return false; }
    const uint16_t config = getConfig();
    if (_error != Error::OK) return false;
    return writeEeprom(EE_CONFIG1, (uint16_t)((config & ~0x3800) | (code << 11)));
}

uint8_t MLX90614Full::getAddress() {
    return (uint8_t)(readEeprom(EE_ADDRESS) & 0x7F);
}

bool MLX90614Full::setAddress(uint8_t address) {
    if (address < 0x01 || address > 0x7F) { _error = Error::INVALID_ARGUMENT; return false; }
    const uint16_t w = readEeprom(EE_ADDRESS);
    if (_error != Error::OK) return false;
    return writeEeprom(EE_ADDRESS, (uint16_t)((w & 0xFF00) | address));
}

bool MLX90614Full::getRange(float& toMinC, float& toMaxC) {
    const uint16_t lo = readEeprom(EE_TOMIN);
    if (_error != Error::OK) return false;
    const uint16_t hi = readEeprom(EE_TOMAX);
    if (_error != Error::OK) return false;
    toMinC = (float)(lo / 100.0 - 273.15);
    toMaxC = (float)(hi / 100.0 - 273.15);
    return true;
}

bool MLX90614Full::setRange(float toMinC, float toMaxC) {
    const double lo = ((double)toMinC + 273.15) * 100.0;
    const double hi = ((double)toMaxC + 273.15) * 100.0;
    if (!(lo >= -0.5 && lo <= hi && hi < 65535.5)) { _error = Error::INVALID_ARGUMENT; return false; }
    return writeEeprom(EE_TOMIN, (uint16_t)(lo + 0.5)) && writeEeprom(EE_TOMAX, (uint16_t)(hi + 0.5));
}

uint16_t MLX90614Full::readFlags() {
    _error = Error::OK;
    uint16_t w;
    return _readWord(CMD_FLAGS, w) ? w : 0;
}

uint64_t MLX90614Full::readId() {
    uint64_t id = 0;
    for (uint8_t i = 0; i < 4; i++) {
        const uint16_t w = readEeprom(EE_ID + i);
        if (_error != Error::OK) return 0;
        id |= (uint64_t)w << (16 * i);
    }
    return id;
}

bool MLX90614Full::sleep() {
    _error = Error::OK;
    const uint8_t frame[2] = {(uint8_t)(_address << 1), CMD_SLEEP};
    const uint8_t data[2] = {CMD_SLEEP, crc8(frame, 2)};
    _connection.write(data, 2);
    if (!_connection.ok()) { _error = Error::BUS; return false; }
    return true;
}

bool MLX90614Full::wake() {
    _error = Error::OK;
    if (_wakePin == nullptr) { _error = Error::NO_WAKE_PIN; return false; }
    _wakePin->set(false);
    periph_delay_ms(WAKE_LOW_MS);
    _wakePin->set(true);
    periph_delay_ms(WAKE_VALID_MS);
    return true;
}
