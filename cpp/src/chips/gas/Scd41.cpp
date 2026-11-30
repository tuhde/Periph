#include "Scd41.h"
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

static const uint32_t CMD_MS = 1;              // execution time of reads / writes
static const uint32_t STOP_MS = 500;
static const uint32_t FRC_MS = 400;
static const uint32_t PERSIST_MS = 800;
static const uint32_t SELF_TEST_MS = 10000;
static const uint32_t FACTORY_RESET_MS = 1200;
static const uint32_t REINIT_MS = 20;
static const uint32_t SINGLE_SHOT_MS = 5000;
static const uint32_t SINGLE_SHOT_RHT_MS = 50;
static const uint32_t POLL_MS = 100;           // data-ready polling period in read()
static const uint32_t TIMEOUT_MS = 6000;       // read() timeout, standard periodic mode
static const uint32_t TIMEOUT_LOW_POWER_MS = 35000;

// --- protocol ---

void SCD41Minimal::_delay(uint32_t ms) { DELAY_MS(ms); }

uint32_t SCD41Minimal::_now() { return periph_now_ms(); }

uint8_t SCD41Minimal::crc8(const uint8_t* data, size_t len) {
    uint8_t crc = 0xFF;
    for (size_t i = 0; i < len; i++) {
        crc ^= data[i];
        for (int b = 0; b < 8; b++) crc = (crc & 0x80) ? (uint8_t)((crc << 1) ^ 0x31) : (uint8_t)(crc << 1);
    }
    return crc;
}

bool SCD41Minimal::_command(uint16_t command) {
    uint8_t buf[2] = {(uint8_t)(command >> 8), (uint8_t)(command & 0xFF)};
    _connection.write(buf, 2);
    if (!_connection.ok()) return _fail(ERR_BUS);
    return true;
}

bool SCD41Minimal::_commandArg(uint16_t command, uint16_t argument) {
    uint8_t buf[5] = {(uint8_t)(command >> 8), (uint8_t)(command & 0xFF),
                      (uint8_t)(argument >> 8), (uint8_t)(argument & 0xFF), 0};
    buf[4] = crc8(buf + 2, 2);
    _connection.write(buf, 5);
    if (!_connection.ok()) return _fail(ERR_BUS);
    return true;
}

bool SCD41Minimal::_readResponse(uint16_t* words, size_t count) {
    uint8_t buf[9];
    if (count > 3) return _fail(ERR_ARG);
    _connection.read(buf, 3 * count);
    if (!_connection.ok()) return _fail(ERR_BUS);
    for (size_t i = 0; i < count; i++) {
        if (crc8(buf + 3 * i, 2) != buf[3 * i + 2]) return _fail(ERR_CRC);
    }
    for (size_t i = 0; i < count; i++) words[i] = (uint16_t)((buf[3 * i] << 8) | buf[3 * i + 1]);
    return true;
}

bool SCD41Minimal::_readWords(uint16_t command, uint16_t* words, size_t count, uint32_t delayMs) {
    if (!_command(command)) return false;
    _delay(delayMs);
    return _readResponse(words, count);
}

bool SCD41Minimal::_start(uint8_t mode) {
    if (!_command(mode == MODE_LOW_POWER ? CMD_START_LOW_POWER_PERIODIC : CMD_START_PERIODIC)) return false;
    _mode = mode;
    return true;
}

bool SCD41Minimal::_stop() {
    if (!_command(CMD_STOP_PERIODIC)) return false;
    _delay(STOP_MS);
    _mode = MODE_IDLE;
    return true;
}

bool SCD41Minimal::_dataReady(bool& ready) {
    uint16_t w;
    if (!_readWords(CMD_DATA_READY, &w, 1)) return false;
    ready = (w & 0x07FF) != 0;
    return true;
}

bool SCD41Minimal::_readMeasurement(SCD41Measurement& out) {
    uint16_t w[3];
    if (!_readWords(CMD_READ_MEASUREMENT, w, 3)) return false;
    out.co2_ppm = (float)w[0];
    out.temperature_c = -45.0f + 175.0f * (float)w[1] / 65536.0f;
    out.humidity_rh = 100.0f * (float)w[2] / 65536.0f;
    return true;
}

// --- Minimal ---

bool SCD41Minimal::init() {
    _error = 0;
    _mode = MODE_IDLE;
    if (!_command(CMD_STOP_PERIODIC)) return false;
    _delay(STOP_MS);
    uint16_t w[3];
    if (!_readWords(CMD_SERIAL_NUMBER, w, 3)) return false;
    return _start(MODE_PERIODIC);
}

bool SCD41Minimal::read(SCD41Measurement& out) {
    _error = 0;
    uint32_t start = _now();
    uint32_t timeout = _mode == MODE_LOW_POWER ? TIMEOUT_LOW_POWER_MS : TIMEOUT_MS;
    for (;;) {
        bool ready = false;
        if (!_dataReady(ready)) return false;
        if (ready) break;
        if (_now() - start >= timeout) return _fail(ERR_TIMEOUT);
        _delay(POLL_MS);
    }
    return _readMeasurement(out);
}

// --- Full: idle handling ---

uint8_t SCD41Full::_idleBegin(bool& ok) {
    _error = 0;
    uint8_t mode = _mode;
    ok = (mode == MODE_IDLE) || _stop();
    return mode;
}

bool SCD41Full::_idleEnd(uint8_t mode, bool ok) {
    if (mode == MODE_IDLE) return ok;
    int error = _error;
    bool restarted = _start(mode);
    if (!ok) { _error = error; return false; }
    return restarted;
}

bool SCD41Full::_writeIdle(uint16_t command, bool hasArg, uint16_t value, uint32_t delayMs) {
    bool ok;
    uint8_t mode = _idleBegin(ok);
    if (!ok) return false;
    ok = hasArg ? _commandArg(command, value) : _command(command);
    if (ok) _delay(delayMs);
    return _idleEnd(mode, ok);
}

bool SCD41Full::_readIdle(uint16_t command, uint16_t* words, size_t count, uint32_t delayMs) {
    bool ok;
    uint8_t mode = _idleBegin(ok);
    if (!ok) return false;
    ok = _readWords(command, words, count, delayMs);
    return _idleEnd(mode, ok);
}

// --- Full: measurement ---

float SCD41Full::read_co2() {
    SCD41Measurement m;
    return read(m) ? m.co2_ppm : NAN;
}

float SCD41Full::read_temperature() {
    SCD41Measurement m;
    return read(m) ? m.temperature_c : NAN;
}

float SCD41Full::read_humidity() {
    SCD41Measurement m;
    return read(m) ? m.humidity_rh : NAN;
}

bool SCD41Full::data_ready(bool& ready) {
    _error = 0;
    return _dataReady(ready);
}

bool SCD41Full::read_measurement(SCD41Measurement& out) {
    _error = 0;
    return _readMeasurement(out);
}

bool SCD41Full::start_periodic() {
    _error = 0;
    if (_mode != MODE_IDLE && !_stop()) return false;
    return _start(MODE_PERIODIC);
}

bool SCD41Full::start_low_power_periodic() {
    _error = 0;
    if (_mode != MODE_IDLE && !_stop()) return false;
    return _start(MODE_LOW_POWER);
}

bool SCD41Full::stop_periodic() {
    _error = 0;
    return _stop();
}

bool SCD41Full::_singleShot(uint16_t command, uint32_t delayMs, SCD41Measurement& out) {
    bool ok;
    uint8_t mode = _idleBegin(ok);
    if (!ok) return false;
    SCD41Measurement m;
    ok = _command(command);
    if (ok) {
        _delay(delayMs);
        ok = _readMeasurement(m);
    }
    if (!_idleEnd(mode, ok)) return false;
    out = m;
    return true;
}

bool SCD41Full::measure_single_shot(SCD41Measurement& out) {
    return _singleShot(CMD_MEASURE_SINGLE_SHOT, SINGLE_SHOT_MS, out);
}

bool SCD41Full::measure_single_shot_rht_only(float& temperatureC, float& humidityRh) {
    SCD41Measurement m;
    if (!_singleShot(CMD_MEASURE_SINGLE_SHOT_RHT_ONLY, SINGLE_SHOT_RHT_MS, m)) return false;
    temperatureC = m.temperature_c;
    humidityRh = m.humidity_rh;
    return true;
}

// --- Full: compensation ---

bool SCD41Full::set_temperature_offset(float kelvin) {
    _error = 0;
    float raw = kelvin * 65536.0f / 175.0f + 0.5f;
    if (!(kelvin >= 0.0f) || raw >= 65536.0f) return _fail(ERR_ARG);
    return _writeIdle(CMD_SET_TEMPERATURE_OFFSET, true, (uint16_t)raw, CMD_MS);
}

float SCD41Full::get_temperature_offset() {
    uint16_t w;
    if (!_readIdle(CMD_GET_TEMPERATURE_OFFSET, &w, 1, CMD_MS)) return NAN;
    return 175.0f * (float)w / 65536.0f;
}

bool SCD41Full::set_altitude(uint16_t metres) {
    return _writeIdle(CMD_SET_ALTITUDE, true, metres, CMD_MS);
}

int32_t SCD41Full::get_altitude() {
    uint16_t w;
    if (!_readIdle(CMD_GET_ALTITUDE, &w, 1, CMD_MS)) return -1;
    return w;
}

bool SCD41Full::set_ambient_pressure(uint32_t pressurePa) {
    _error = 0;
    uint32_t hpa = (pressurePa + 50) / 100;
    if (pressurePa > 6553549u) return _fail(ERR_ARG);
    if (!_commandArg(CMD_SET_AMBIENT_PRESSURE, (uint16_t)hpa)) return false;
    _delay(CMD_MS);
    return true;
}

// --- Full: calibration ---

bool SCD41Full::set_auto_calibration(bool enabled) {
    return _writeIdle(CMD_SET_ASC, true, enabled ? 1 : 0, CMD_MS);
}

bool SCD41Full::get_auto_calibration(bool& enabled) {
    uint16_t w;
    if (!_readIdle(CMD_GET_ASC, &w, 1, CMD_MS)) return false;
    enabled = (w != 0);
    return true;
}

bool SCD41Full::force_recalibration(uint16_t ppm, int32_t& correction) {
    bool ok;
    uint8_t mode = _idleBegin(ok);
    if (!ok) return false;
    uint16_t w = 0;
    ok = _commandArg(CMD_FORCED_RECALIBRATION, ppm);
    if (ok) {
        _delay(FRC_MS);
        ok = _readResponse(&w, 1);
    }
    if (ok && w == 0xFFFF) ok = _fail(ERR_FRC);
    if (!_idleEnd(mode, ok)) return false;
    correction = (int32_t)w - 0x8000;
    return true;
}

// --- Full: maintenance ---

bool SCD41Full::persist_settings() {
    return _writeIdle(CMD_PERSIST_SETTINGS, false, 0, PERSIST_MS);
}

bool SCD41Full::serial_number(uint64_t& serial) {
    uint16_t w[3];
    if (!_readIdle(CMD_SERIAL_NUMBER, w, 3, CMD_MS)) return false;
    serial = ((uint64_t)w[0] << 32) | ((uint64_t)w[1] << 16) | w[2];
    return true;
}

bool SCD41Full::self_test(bool& ok) {
    uint16_t w;
    if (!_readIdle(CMD_SELF_TEST, &w, 1, SELF_TEST_MS)) return false;
    ok = (w == 0);
    return true;
}

bool SCD41Full::factory_reset() {
    return _writeIdle(CMD_FACTORY_RESET, false, 0, FACTORY_RESET_MS);
}

bool SCD41Full::reinit() {
    return _writeIdle(CMD_REINIT, false, 0, REINIT_MS);
}

// --- Full: raw access ---

int32_t SCD41Full::read_word(uint16_t command) {
    _error = 0;
    uint16_t w;
    if (!_readWords(command, &w, 1)) return -1;
    return w;
}

bool SCD41Full::write_word(uint16_t command, uint16_t value) {
    _error = 0;
    if (!_commandArg(command, value)) return false;
    _delay(CMD_MS);
    return true;
}
