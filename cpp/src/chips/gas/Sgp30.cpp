#include "Sgp30.h"
#include <math.h>

#if defined(__linux__)
#include <unistd.h>
#define DELAY_MS(ms) usleep((ms) * 1000)
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
#define DELAY_MS(ms) k_sleep(K_MSEC(ms))
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms) > 0 ? pdMS_TO_TICKS(ms) : 1)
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

static const uint32_t INIT_MS = 10;
static const uint32_t MEASURE_MS = 12;
static const uint32_t RAW_MS = 25;
static const uint32_t BASELINE_MS = 10;
static const uint32_t HUMIDITY_MS = 10;
static const uint32_t TEST_MS = 220;
static const uint32_t FEATURE_MS = 10;
static const uint32_t SERIAL_MS = 1;
static const uint32_t RESET_MS = 1;
static const uint32_t CMD_MS = 10;
static const size_t MAX_WORDS = 4;

// --- protocol ---

void SGP30Minimal::_delay(uint32_t ms) { DELAY_MS(ms); }

uint8_t SGP30Minimal::crc8(const uint8_t* data, size_t len) {
    uint8_t crc = 0xFF;
    for (size_t i = 0; i < len; i++) {
        crc ^= data[i];
        for (int b = 0; b < 8; b++) crc = (crc & 0x80) ? (uint8_t)((crc << 1) ^ 0x31) : (uint8_t)(crc << 1);
    }
    return crc;
}

float SGP30Minimal::absolute_humidity(float humidityRh, float temperatureC) {
    float t = temperatureC;
    return 216.7f * (humidityRh / 100.0f * 6.112f * expf(17.62f * t / (243.12f + t))) / (273.15f + t);
}

bool SGP30Minimal::_command(uint16_t command, const uint16_t* words, size_t count) {
    uint8_t buf[2 + 3 * MAX_WORDS];
    if (count > MAX_WORDS) return _fail(ERR_ARG);
    buf[0] = (uint8_t)(command >> 8);
    buf[1] = (uint8_t)(command & 0xFF);
    for (size_t i = 0; i < count; i++) {
        uint8_t* p = buf + 2 + 3 * i;
        p[0] = (uint8_t)(words[i] >> 8);
        p[1] = (uint8_t)(words[i] & 0xFF);
        p[2] = crc8(p, 2);
    }
    _connection.write(buf, 2 + 3 * count);
    if (!_connection.ok()) return _fail(ERR_BUS);
    return true;
}

bool SGP30Minimal::_readResponse(uint16_t* words, size_t count) {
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

bool SGP30Minimal::_readWords(uint16_t command, uint16_t* words, size_t count, uint32_t delayMs) {
    if (!_command(command)) return false;
    _delay(delayMs);
    return _readResponse(words, count);
}

bool SGP30Minimal::_initAirQuality() {
    if (!_command(CMD_INIT_AIR_QUALITY)) return false;
    _delay(INIT_MS);
    return true;
}

// --- Minimal API ---

bool SGP30Minimal::init() {
    _error = 0;
    uint16_t w[3];
    if (!_readWords(CMD_GET_SERIAL_ID, w, 3, SERIAL_MS)) return false;
    return _initAirQuality();
}

bool SGP30Minimal::read(SGP30Measurement& out) {
    uint16_t w[2];
    if (!_readWords(CMD_MEASURE_AIR_QUALITY, w, 2, MEASURE_MS)) return false;
    out.co2eq_ppm = w[0];
    out.tvoc_ppb = w[1];
    return true;
}

// --- Full API ---

int32_t SGP30Full::read_co2eq() {
    SGP30Measurement m;
    return read(m) ? (int32_t)m.co2eq_ppm : -1;
}

int32_t SGP30Full::read_tvoc() {
    SGP30Measurement m;
    return read(m) ? (int32_t)m.tvoc_ppb : -1;
}

bool SGP30Full::read_raw(uint16_t& h2, uint16_t& ethanol) {
    uint16_t w[2];
    if (!_readWords(CMD_MEASURE_RAW, w, 2, RAW_MS)) return false;
    h2 = w[0];
    ethanol = w[1];
    return true;
}

bool SGP30Full::get_baseline(uint16_t& co2eq, uint16_t& tvoc) {
    uint16_t w[2];
    if (!_readWords(CMD_GET_BASELINE, w, 2, BASELINE_MS)) return false;
    co2eq = w[0];
    tvoc = w[1];
    return true;
}

bool SGP30Full::set_baseline(uint16_t co2eq, uint16_t tvoc) {
    const uint16_t w[2] = {tvoc, co2eq};
    if (!_command(CMD_SET_BASELINE, w, 2)) return false;
    _delay(BASELINE_MS);
    return true;
}

bool SGP30Full::set_humidity(float absoluteHumidityGM3) {
    if (!(absoluteHumidityGM3 >= 0.0f)) return _fail(ERR_ARG);
    float scaled = floorf(absoluteHumidityGM3 * 256.0f + 0.5f);
    if (scaled > 65535.0f) return _fail(ERR_ARG);
    const uint16_t w = (uint16_t)scaled;
    if (!_command(CMD_SET_HUMIDITY, &w, 1)) return false;
    _delay(HUMIDITY_MS);
    return true;
}

float SGP30Full::set_humidity_from_rh(float humidityRh, float temperatureC) {
    float ah = absolute_humidity(humidityRh, temperatureC);
    return set_humidity(ah) ? ah : -1.0f;
}

bool SGP30Full::init_air_quality() { return _initAirQuality(); }

bool SGP30Full::self_test(bool& passed) {
    uint16_t w;
    if (!_readWords(CMD_MEASURE_TEST, &w, 1, TEST_MS)) return false;
    passed = w == SELF_TEST_PASSED;
    return true;
}

int32_t SGP30Full::feature_set() {
    uint16_t w;
    return _readWords(CMD_GET_FEATURE_SET, &w, 1, FEATURE_MS) ? (int32_t)w : -1;
}

bool SGP30Full::serial_id(uint64_t& serial) {
    uint16_t w[3];
    if (!_readWords(CMD_GET_SERIAL_ID, w, 3, SERIAL_MS)) return false;
    serial = ((uint64_t)w[0] << 32) | ((uint64_t)w[1] << 16) | w[2];
    return true;
}

bool SGP30Full::soft_reset(Connection& generalCall) {
    const uint8_t b = GENERAL_CALL_RESET;
    generalCall.write(&b, 1);
    if (!generalCall.ok()) return _fail(ERR_BUS);
    _delay(RESET_MS);
    return _initAirQuality();
}

int32_t SGP30Full::read_word(uint16_t command) {
    uint16_t w;
    return _readWords(command, &w, 1, CMD_MS) ? (int32_t)w : -1;
}

bool SGP30Full::write_command(uint16_t command, const uint8_t* data, size_t len) {
    if ((len & 1) || len > 2 * MAX_WORDS || (len && !data)) return _fail(ERR_ARG);
    uint16_t w[MAX_WORDS];
    for (size_t i = 0; i < len / 2; i++) w[i] = (uint16_t)((data[2 * i] << 8) | data[2 * i + 1]);
    if (!_command(command, w, len / 2)) return false;
    _delay(CMD_MS);
    return true;
}
