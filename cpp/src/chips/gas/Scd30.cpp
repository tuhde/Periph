#include "Scd30.h"
#include <string.h>
#include <math.h>

#if defined(__linux__)
#include <time.h>
#include <unistd.h>
#define DELAY_MS(ms) usleep((ms) * 1000)
static uint32_t periph_now_ms() {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint32_t)(ts.tv_sec * 1000u + ts.tv_nsec / 1000000);
}
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
#define DELAY_MS(ms) k_sleep(K_MSEC(ms))
static uint32_t periph_now_ms() { return k_uptime_get_32(); }
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms) > 0 ? pdMS_TO_TICKS(ms) : 1)
static uint32_t periph_now_ms() { return (uint32_t)(xTaskGetTickCount() * portTICK_PERIOD_MS); }
#elif __has_include(<stm32f4xx_hal.h>)
#include <stm32f4xx_hal.h>
#define DELAY_MS(ms) HAL_Delay(ms)
static uint32_t periph_now_ms() { return HAL_GetTick(); }
#elif __has_include(<pico/time.h>)
#include <pico/time.h>
#define DELAY_MS(ms) sleep_ms(ms)
static uint32_t periph_now_ms() { return to_ms_since_boot(get_absolute_time()); }
#else
#include <Arduino.h>
#define DELAY_MS(ms) delay(ms)
static uint32_t periph_now_ms() { return millis(); }
#endif

static const uint32_t READ_DELAY_MS = 3;   // command → response
static const uint32_t POLL_MS = 100;       // data-ready polling period in read()
static const uint32_t MARGIN_MS = 1000;    // read() timeout = interval + margin
static const uint32_t RESET_MS = 2000;     // start-up after a soft reset

// --- protocol ---

uint8_t SCD30Minimal::crc8(const uint8_t* data, size_t len) {
    uint8_t crc = 0xFF;
    for (size_t i = 0; i < len; i++) {
        crc ^= data[i];
        for (int b = 0; b < 8; b++) crc = (crc & 0x80) ? (uint8_t)((crc << 1) ^ 0x31) : (uint8_t)(crc << 1);
    }
    return crc;
}

bool SCD30Minimal::_command(uint16_t command) {
    uint8_t buf[2] = {(uint8_t)(command >> 8), (uint8_t)(command & 0xFF)};
    _connection.write(buf, 2);
    if (!_connection.ok()) return _fail(ERR_BUS);
    return true;
}

bool SCD30Minimal::_commandArg(uint16_t command, uint16_t argument) {
    uint8_t buf[5] = {(uint8_t)(command >> 8), (uint8_t)(command & 0xFF),
                      (uint8_t)(argument >> 8), (uint8_t)(argument & 0xFF), 0};
    buf[4] = crc8(buf + 2, 2);
    _connection.write(buf, 5);
    if (!_connection.ok()) return _fail(ERR_BUS);
    return true;
}

bool SCD30Minimal::_readWords(uint16_t command, uint16_t* words, size_t count) {
    uint8_t buf[18];
    if (count > 6) return _fail(ERR_ARG);
    if (!_command(command)) return false;
    DELAY_MS(READ_DELAY_MS);
    _connection.read(buf, 3 * count);
    if (!_connection.ok()) return _fail(ERR_BUS);
    for (size_t i = 0; i < count; i++) {
        if (crc8(buf + 3 * i, 2) != buf[3 * i + 2]) return _fail(ERR_CRC);
    }
    for (size_t i = 0; i < count; i++) words[i] = (uint16_t)((buf[3 * i] << 8) | buf[3 * i + 1]);
    return true;
}

bool SCD30Minimal::_start(uint32_t pressurePa) {
    if (!_commandArg(CMD_START, (uint16_t)(pressurePa ? (pressurePa + 50) / 100 : 0))) return false;
    _pressurePa = pressurePa;
    _running = true;
    return true;
}

bool SCD30Minimal::_dataReady(bool& ready) {
    uint16_t w;
    if (!_readWords(CMD_DATA_READY, &w, 1)) return false;
    ready = (w == 1);
    return true;
}

static float word_float(uint16_t msw, uint16_t lsw) {
    uint32_t bits = ((uint32_t)msw << 16) | lsw;
    float f;
    memcpy(&f, &bits, sizeof f);
    return f;
}

bool SCD30Minimal::_readMeasurement(SCD30Measurement& out) {
    uint16_t w[6];
    if (!_readWords(CMD_READ_MEASUREMENT, w, 6)) return false;
    out.co2_ppm = word_float(w[0], w[1]);
    out.temperature_c = word_float(w[2], w[3]);
    out.humidity_rh = word_float(w[4], w[5]);
    return true;
}

// --- Minimal ---

bool SCD30Minimal::init() {
    _error = 0;
    uint16_t w;
    if (!_readWords(CMD_FIRMWARE, &w, 1)) return false;
    if (!_readWords(CMD_INTERVAL, &w, 1)) return false;
    _interval = (w >= 2 && w <= 1800) ? w : 2;
    return _start(0);
}

bool SCD30Minimal::read(SCD30Measurement& out) {
    _error = 0;
    uint32_t start = periph_now_ms();
    uint32_t timeout = (uint32_t)_interval * 1000u + MARGIN_MS;
    for (;;) {
        bool ready = false;
        if (!_dataReady(ready)) return false;
        if (ready) break;
        if (periph_now_ms() - start >= timeout) return _fail(ERR_TIMEOUT);
        DELAY_MS(POLL_MS);
    }
    return _readMeasurement(out);
}

// --- Full ---

float SCD30Full::read_co2() {
    SCD30Measurement m;
    return read(m) ? m.co2_ppm : NAN;
}

float SCD30Full::read_temperature() {
    SCD30Measurement m;
    return read(m) ? m.temperature_c : NAN;
}

float SCD30Full::read_humidity() {
    SCD30Measurement m;
    return read(m) ? m.humidity_rh : NAN;
}

bool SCD30Full::data_ready(bool& ready) {
    _error = 0;
    return _dataReady(ready);
}

bool SCD30Full::read_measurement(SCD30Measurement& out) {
    _error = 0;
    return _readMeasurement(out);
}

bool SCD30Full::start(uint32_t pressurePa) {
    _error = 0;
    if (pressurePa != 0 && (pressurePa < 70000 || pressurePa > 140000)) return _fail(ERR_ARG);
    return _start(pressurePa);
}

bool SCD30Full::stop() {
    _error = 0;
    if (!_command(CMD_STOP)) return false;
    _running = false;
    return true;
}

bool SCD30Full::set_interval(uint16_t seconds) {
    _error = 0;
    if (seconds < 2 || seconds > 1800) return _fail(ERR_ARG);
    if (!_commandArg(CMD_INTERVAL, seconds)) return false;
    _interval = seconds;
    return true;
}

int32_t SCD30Full::get_interval() {
    return read_word(CMD_INTERVAL);
}

bool SCD30Full::set_auto_calibration(bool enabled) {
    _error = 0;
    return _commandArg(CMD_ASC, enabled ? 1 : 0);
}

bool SCD30Full::get_auto_calibration(bool& enabled) {
    int32_t w = read_word(CMD_ASC);
    if (w < 0) return false;
    enabled = (w == 1);
    return true;
}

bool SCD30Full::set_forced_calibration(uint16_t ppm) {
    _error = 0;
    if (ppm < 400 || ppm > 2000) return _fail(ERR_ARG);
    return _commandArg(CMD_FRC, ppm);
}

int32_t SCD30Full::get_forced_calibration() {
    return read_word(CMD_FRC);
}

bool SCD30Full::set_temperature_offset(float kelvin) {
    _error = 0;
    if (!(kelvin >= 0.0f) || kelvin * 100.0f + 0.5f >= 65536.0f) return _fail(ERR_ARG);
    return _commandArg(CMD_TEMPERATURE_OFFSET, (uint16_t)(kelvin * 100.0f + 0.5f));
}

float SCD30Full::get_temperature_offset() {
    int32_t w = read_word(CMD_TEMPERATURE_OFFSET);
    return w < 0 ? NAN : w / 100.0f;
}

bool SCD30Full::set_altitude(uint16_t metres) {
    _error = 0;
    return _commandArg(CMD_ALTITUDE, metres);
}

int32_t SCD30Full::get_altitude() {
    return read_word(CMD_ALTITUDE);
}

bool SCD30Full::firmware_version(uint8_t& major, uint8_t& minor) {
    int32_t w = read_word(CMD_FIRMWARE);
    if (w < 0) return false;
    major = (uint8_t)(w >> 8);
    minor = (uint8_t)(w & 0xFF);
    return true;
}

bool SCD30Full::soft_reset() {
    _error = 0;
    if (!_command(CMD_SOFT_RESET)) return false;
    DELAY_MS(RESET_MS);
    if (_running) return _start(_pressurePa);
    return true;
}

int32_t SCD30Full::read_word(uint16_t command) {
    _error = 0;
    uint16_t w;
    if (!_readWords(command, &w, 1)) return -1;
    return w;
}

bool SCD30Full::write_word(uint16_t command, uint16_t value) {
    _error = 0;
    return _commandArg(command, value);
}
