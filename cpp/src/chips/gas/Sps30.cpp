#include "Sps30.h"
#include <string.h>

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

static const uint16_t MEASUREMENT_MODE = 0x0300;  // data bytes 0x03 (mode), 0x00 (dummy)
static const uint32_t COMMAND_MS = 20;
static const uint32_t RESET_MS = 100;
static const uint32_t FAN_CLEANING_MS = 10000;
static const uint32_t POLL_MS = 100;
static const int POLL_COUNT = 40;                 // 1 s sampling interval + 3 s margin
static const size_t STRING_WORDS = 16;            // 32 characters, 2 per word + CRC
static const size_t VALUE_WORDS = 20;             // 10 floats
static const size_t MAX_WORDS = 4;

// --- protocol ---

void SPS30Minimal::_delay(uint32_t ms) { DELAY_MS(ms); }

uint8_t SPS30Minimal::crc8(const uint8_t* data, size_t len) {
    uint8_t crc = 0xFF;
    for (size_t i = 0; i < len; i++) {
        crc ^= data[i];
        for (int b = 0; b < 8; b++) crc = (crc & 0x80) ? (uint8_t)((crc << 1) ^ 0x31) : (uint8_t)(crc << 1);
    }
    return crc;
}

bool SPS30Minimal::_writePointer(uint16_t pointer, const uint16_t* words, size_t count) {
    uint8_t buf[2 + 3 * MAX_WORDS];
    if (count > MAX_WORDS) return _fail(ERR_ARG);
    buf[0] = (uint8_t)(pointer >> 8);
    buf[1] = (uint8_t)(pointer & 0xFF);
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

bool SPS30Minimal::_command(uint16_t pointer, const uint16_t* words, size_t count) {
    if (!_writePointer(pointer, words, count)) return false;
    _delay(COMMAND_MS);
    return true;
}

bool SPS30Minimal::_readBytes(uint16_t pointer, uint8_t* out, size_t words) {
    uint8_t buf[3 * VALUE_WORDS];
    if (words > VALUE_WORDS) return _fail(ERR_ARG);
    if (!_writePointer(pointer)) return false;
    _connection.read(buf, 3 * words);
    if (!_connection.ok()) return _fail(ERR_BUS);
    for (size_t i = 0; i < words; i++) {
        if (crc8(buf + 3 * i, 2) != buf[3 * i + 2]) return _fail(ERR_CRC);
    }
    for (size_t i = 0; i < words; i++) {
        out[2 * i] = buf[3 * i];
        out[2 * i + 1] = buf[3 * i + 1];
    }
    return true;
}

bool SPS30Minimal::_readString(uint16_t pointer, char* buf, size_t len) {
    uint8_t raw[2 * STRING_WORDS];
    if (!_readBytes(pointer, raw, STRING_WORDS)) return false;
    if (!buf || len == 0) return true;
    size_t n = 0;
    while (n < sizeof(raw) && raw[n] != 0 && n + 1 < len) {
        buf[n] = (char)raw[n];
        n++;
    }
    buf[n] = '\0';
    return true;
}

bool SPS30Minimal::_isReady(bool& ready) {
    uint8_t b[2];
    if (!_readBytes(PTR_READ_DATA_READY, b, 1)) return false;
    ready = b[1] == 0x01;
    return true;
}

static float beFloat(const uint8_t* p) {
    uint32_t u = ((uint32_t)p[0] << 24) | ((uint32_t)p[1] << 16) | ((uint32_t)p[2] << 8) | p[3];
    float f;
    memcpy(&f, &u, sizeof(f));
    return f;
}

bool SPS30Minimal::_readValues(SPS30Measurement& out) {
    bool ready = false;
    for (int i = 0; i < POLL_COUNT; i++) {
        if (!_isReady(ready)) return false;
        if (ready) break;
        _delay(POLL_MS);
    }
    if (!ready) return _fail(ERR_TIMEOUT);
    uint8_t raw[2 * VALUE_WORDS];
    if (!_readBytes(PTR_READ_MEASURED_VALUES, raw, VALUE_WORDS)) return false;
    out.pm1_0 = beFloat(raw);
    out.pm2_5 = beFloat(raw + 4);
    out.pm4_0 = beFloat(raw + 8);
    out.pm10 = beFloat(raw + 12);
    out.nc0_5 = beFloat(raw + 16);
    out.nc1_0 = beFloat(raw + 20);
    out.nc2_5 = beFloat(raw + 24);
    out.nc4_0 = beFloat(raw + 28);
    out.nc10 = beFloat(raw + 32);
    out.typical_size_um = beFloat(raw + 36);
    return true;
}

// --- Minimal API ---

bool SPS30Minimal::init() {
    _error = 0;
    if (!_readString(PTR_ARTICLE_CODE, nullptr, 0)) return false;
    return _command(PTR_START_MEASUREMENT, &MEASUREMENT_MODE, 1);
}

bool SPS30Minimal::read(SPS30Mass& out) {
    SPS30Measurement m;
    if (!_readValues(m)) return false;
    out.pm1_0 = m.pm1_0;
    out.pm2_5 = m.pm2_5;
    out.pm4_0 = m.pm4_0;
    out.pm10 = m.pm10;
    return true;
}

// --- Full API ---

bool SPS30Full::read_all(SPS30Measurement& out) {
    SPS30Measurement m;
    if (!_readValues(m)) return false;
    out = m;
    return true;
}

bool SPS30Full::read_number_concentration(SPS30NumberConcentration& out) {
    SPS30Measurement m;
    if (!_readValues(m)) return false;
    out.nc0_5 = m.nc0_5;
    out.nc1_0 = m.nc1_0;
    out.nc2_5 = m.nc2_5;
    out.nc4_0 = m.nc4_0;
    out.nc10 = m.nc10;
    return true;
}

bool SPS30Full::data_ready(bool& ready) { return _isReady(ready); }

bool SPS30Full::start() { return _command(PTR_START_MEASUREMENT, &MEASUREMENT_MODE, 1); }

bool SPS30Full::stop() { return _command(PTR_STOP_MEASUREMENT); }

bool SPS30Full::set_cleaning_interval(uint32_t seconds) {
    const uint16_t w[2] = {(uint16_t)(seconds >> 16), (uint16_t)(seconds & 0xFFFF)};
    return _command(PTR_AUTO_CLEANING_INTERVAL, w, 2);
}

bool SPS30Full::get_cleaning_interval(uint32_t& seconds) {
    uint8_t b[4];
    if (!_readBytes(PTR_AUTO_CLEANING_INTERVAL, b, 2)) return false;
    seconds = ((uint32_t)b[0] << 24) | ((uint32_t)b[1] << 16) | ((uint32_t)b[2] << 8) | b[3];
    return true;
}

bool SPS30Full::start_fan_cleaning() {
    if (!_writePointer(PTR_START_FAN_CLEANING)) return false;
    _delay(FAN_CLEANING_MS);
    return true;
}

bool SPS30Full::article_code(char* buf, size_t len) {
    if (!buf || len == 0) return _fail(ERR_ARG);
    return _readString(PTR_ARTICLE_CODE, buf, len);
}

bool SPS30Full::serial_number(char* buf, size_t len) {
    if (!buf || len == 0) return _fail(ERR_ARG);
    return _readString(PTR_SERIAL_NUMBER, buf, len);
}

bool SPS30Full::reset() {
    if (!_writePointer(PTR_RESET)) return false;
    _delay(RESET_MS);
    return true;
}

int32_t SPS30Full::read_word(uint16_t pointer) {
    uint8_t b[2];
    return _readBytes(pointer, b, 1) ? (int32_t)(((uint16_t)b[0] << 8) | b[1]) : -1;
}

bool SPS30Full::write_command(uint16_t pointer, const uint8_t* data, size_t len) {
    if ((len & 1) || len > 2 * MAX_WORDS || (len && !data)) return _fail(ERR_ARG);
    uint16_t w[MAX_WORDS];
    for (size_t i = 0; i < len / 2; i++) w[i] = (uint16_t)((data[2 * i] << 8) | data[2 * i + 1]);
    return _command(pointer, w, len / 2);
}
