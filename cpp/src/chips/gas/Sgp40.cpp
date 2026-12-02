#include "Sgp40.h"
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

static const uint32_t MEASURE_MS = 30;
static const uint32_t SELF_TEST_MS = 320;
static const uint32_t SHORT_MS = 1;
static const uint32_t RESET_MS = 1;
static const size_t MAX_WORDS = 4;

// --- Gas Index Algorithm (VOC variant, default tuning) ---
// Port of Sensirion's gas-index-algorithm 3.2.0 (BSD 3-Clause, Copyright (c) 2022 Sensirion AG).

static const float INITIAL_BLACKOUT = 45.0f;
static const float INDEX_GAIN = 230.0f;
static const float SRAW_STD_INITIAL = 50.0f;
static const float SRAW_STD_BONUS = 220.0f;
static const float TAU_INITIAL_MEAN = 20.0f;
static const float INIT_DURATION_MEAN = 3600.0f * 0.75f;
static const float INIT_TRANSITION_MEAN = 0.01f;
static const float TAU_INITIAL_VARIANCE = 2500.0f;
static const float INIT_DURATION_VARIANCE = 3600.0f * 1.45f;
static const float INIT_TRANSITION_VARIANCE = 0.01f;
static const float GATING_THRESHOLD = 340.0f;
static const float GATING_THRESHOLD_INITIAL = 510.0f;
static const float GATING_THRESHOLD_TRANSITION = 0.09f;
static const float GATING_MAX_DURATION_MINUTES = 60.0f * 3.0f;
static const float GATING_MAX_RATIO = 0.3f;
static const float SIGMOID_L = 500.0f;
static const float SIGMOID_K = -0.0065f;
static const float SIGMOID_X0 = 213.0f;
static const float INDEX_OFFSET = 100.0f;
static const float LP_TAU_FAST = 20.0f;
static const float LP_TAU_SLOW = 500.0f;
static const float LP_ALPHA = -0.2f;
static const int32_t SRAW_MINIMUM = 20000;
static const float TAU_MEAN_HOURS = 12.0f;
static const float TAU_VARIANCE_HOURS = 12.0f;
static const float GAMMA_SCALING = 64.0f;
static const float ADDITIONAL_GAMMA_MEAN_SCALING = 8.0f;
static const float FIX16_MAX = 32767.0f;
static const float SAMPLING_INTERVAL = 1.0f;

static float sigmoid(float k, float x0, float sample) {
    float x = k * (sample - x0);
    if (x < -50.0f) return 1.0f;
    if (x > 50.0f) return 0.0f;
    return 1.0f / (1.0f + expf(x));
}

static float sigmoid_scaled(float sample) {
    float x = SIGMOID_K * (sample - SIGMOID_X0);
    if (x < -50.0f) return SIGMOID_L;
    if (x > 50.0f) return 0.0f;
    if (sample >= 0.0f) {
        // the VOC offset default (100) is not 1, so shift = (L - 5 * offset) / 4 = 0
        float shift = (SIGMOID_L - 5.0f * INDEX_OFFSET) / 4.0f;
        return ((SIGMOID_L + shift) / (1.0f + expf(x))) - shift;
    }
    return SIGMOID_L / (1.0f + expf(x));
}

void GasIndexAlgorithm::reset() {
    _uptime = 0.0f;
    _sraw = 0.0f;
    _gasIndex = 0.0f;
    _initialized = false;
    _mean = 0.0f;
    _srawOffset = 0.0f;
    _std = SRAW_STD_INITIAL;
    const float h = SAMPLING_INTERVAL / 3600.0f;
    _gammaMean = (ADDITIONAL_GAMMA_MEAN_SCALING * GAMMA_SCALING * h) / (TAU_MEAN_HOURS + h);
    _gammaVariance = (GAMMA_SCALING * h) / (TAU_VARIANCE_HOURS + h);
    _gammaInitialMean = (ADDITIONAL_GAMMA_MEAN_SCALING * GAMMA_SCALING * SAMPLING_INTERVAL) /
                        (TAU_INITIAL_MEAN + SAMPLING_INTERVAL);
    _gammaInitialVariance = (GAMMA_SCALING * SAMPLING_INTERVAL) / (TAU_INITIAL_VARIANCE + SAMPLING_INTERVAL);
    _gMean = 0.0f;
    _gVariance = 0.0f;
    _uptimeGamma = 0.0f;
    _uptimeGating = 0.0f;
    _gatingDurationMinutes = 0.0f;
    _moxStd = _std;
    _moxMean = _mean + _srawOffset;
    _a1 = SAMPLING_INTERVAL / (LP_TAU_FAST + SAMPLING_INTERVAL);
    _a2 = SAMPLING_INTERVAL / (LP_TAU_SLOW + SAMPLING_INTERVAL);
    _lpInitialized = false;
    _x1 = _x2 = _x3 = 0.0f;
}

void GasIndexAlgorithm::_calculateGamma() {
    const float limit = FIX16_MAX - SAMPLING_INTERVAL;
    if (_uptimeGamma < limit) _uptimeGamma += SAMPLING_INTERVAL;
    if (_uptimeGating < limit) _uptimeGating += SAMPLING_INTERVAL;
    const float sigmoidGammaMean = sigmoid(INIT_TRANSITION_MEAN, INIT_DURATION_MEAN, _uptimeGamma);
    const float gammaMean = _gammaMean + (_gammaInitialMean - _gammaMean) * sigmoidGammaMean;
    const float gatingThresholdMean = GATING_THRESHOLD + (GATING_THRESHOLD_INITIAL - GATING_THRESHOLD) *
        sigmoid(INIT_TRANSITION_MEAN, INIT_DURATION_MEAN, _uptimeGating);
    const float sigmoidGatingMean = sigmoid(GATING_THRESHOLD_TRANSITION, gatingThresholdMean, _gasIndex);
    _gMean = sigmoidGatingMean * gammaMean;
    const float sigmoidGammaVariance = sigmoid(INIT_TRANSITION_VARIANCE, INIT_DURATION_VARIANCE, _uptimeGamma);
    const float gammaVariance = _gammaVariance +
        (_gammaInitialVariance - _gammaVariance) * (sigmoidGammaVariance - sigmoidGammaMean);
    const float gatingThresholdVariance = GATING_THRESHOLD + (GATING_THRESHOLD_INITIAL - GATING_THRESHOLD) *
        sigmoid(INIT_TRANSITION_VARIANCE, INIT_DURATION_VARIANCE, _uptimeGating);
    const float sigmoidGatingVariance = sigmoid(GATING_THRESHOLD_TRANSITION, gatingThresholdVariance, _gasIndex);
    _gVariance = sigmoidGatingVariance * gammaVariance;
    _gatingDurationMinutes += (SAMPLING_INTERVAL / 60.0f) *
        ((1.0f - sigmoidGatingMean) * (1.0f + GATING_MAX_RATIO) - GATING_MAX_RATIO);
    if (_gatingDurationMinutes < 0.0f) _gatingDurationMinutes = 0.0f;
    if (_gatingDurationMinutes > GATING_MAX_DURATION_MINUTES) _uptimeGating = 0.0f;
}

void GasIndexAlgorithm::_estimatorProcess(float sraw) {
    if (!_initialized) {
        _initialized = true;
        _srawOffset = sraw;
        _mean = 0.0f;
        return;
    }
    if (_mean >= 100.0f || _mean <= -100.0f) {
        _srawOffset += _mean;
        _mean = 0.0f;
    }
    sraw -= _srawOffset;
    _calculateGamma();
    const float delta = (sraw - _mean) / GAMMA_SCALING;
    const float c = delta < 0.0f ? _std - delta : _std + delta;
    float scaling = 1.0f;
    if (c > 1440.0f) scaling = (c / 1440.0f) * (c / 1440.0f);
    _std = sqrtf(scaling * (GAMMA_SCALING - _gVariance)) *
           sqrtf((_std * (_std / (GAMMA_SCALING * scaling))) + (((_gVariance * delta) / scaling) * delta));
    _mean += (_gMean * delta) / ADDITIONAL_GAMMA_MEAN_SCALING;
}

float GasIndexAlgorithm::_lowpass(float sample) {
    if (!_lpInitialized) {
        _x1 = _x2 = _x3 = sample;
        _lpInitialized = true;
    }
    _x1 = (1.0f - _a1) * _x1 + _a1 * sample;
    _x2 = (1.0f - _a2) * _x2 + _a2 * sample;
    const float delta = fabsf(_x1 - _x2);
    const float tau = (LP_TAU_SLOW - LP_TAU_FAST) * expf(LP_ALPHA * delta) + LP_TAU_FAST;
    const float a3 = SAMPLING_INTERVAL / (SAMPLING_INTERVAL + tau);
    _x3 = (1.0f - a3) * _x3 + a3 * sample;
    return _x3;
}

int32_t GasIndexAlgorithm::process(int32_t sraw) {
    if (_uptime <= INITIAL_BLACKOUT) {
        _uptime += SAMPLING_INTERVAL;
    } else {
        if (sraw > 0 && sraw < 65000) {
            if (sraw < SRAW_MINIMUM + 1) sraw = SRAW_MINIMUM + 1;
            else if (sraw > SRAW_MINIMUM + 32767) sraw = SRAW_MINIMUM + 32767;
            _sraw = (float)(sraw - SRAW_MINIMUM);
        }
        const float model = ((_sraw - _moxMean) / (-1.0f * (_moxStd + SRAW_STD_BONUS))) * INDEX_GAIN;
        _gasIndex = sigmoid_scaled(model);
        _gasIndex = _lowpass(_gasIndex);
        if (_gasIndex < 0.5f) _gasIndex = 0.5f;
        if (_sraw > 0.0f) {
            _estimatorProcess(_sraw);
            _moxStd = _std;
            _moxMean = _mean + _srawOffset;
        }
    }
    return (int32_t)(_gasIndex + 0.5f);
}

// --- protocol ---

void SGP40Minimal::_delay(uint32_t ms) { DELAY_MS(ms); }

uint8_t SGP40Minimal::crc8(const uint8_t* data, size_t len) {
    uint8_t crc = 0xFF;
    for (size_t i = 0; i < len; i++) {
        crc ^= data[i];
        for (int b = 0; b < 8; b++) crc = (crc & 0x80) ? (uint8_t)((crc << 1) ^ 0x31) : (uint8_t)(crc << 1);
    }
    return crc;
}

void SGP40Minimal::compensation_ticks(float humidityRh, float temperatureC, uint16_t& rhTicks, uint16_t& tTicks) {
    float rh = humidityRh < 0.0f ? 0.0f : (humidityRh > 100.0f ? 100.0f : humidityRh);
    float t = temperatureC < -45.0f ? -45.0f : (temperatureC > 130.0f ? 130.0f : temperatureC);
    rhTicks = (uint16_t)floorf(rh * 65535.0f / 100.0f + 0.5f);
    tTicks = (uint16_t)floorf((t + 45.0f) * 65535.0f / 175.0f + 0.5f);
}

bool SGP40Minimal::_command(uint16_t command, const uint16_t* words, size_t count) {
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

bool SGP40Minimal::_readResponse(uint16_t* words, size_t count) {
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

bool SGP40Minimal::_readWords(uint16_t command, uint16_t* words, size_t count, uint32_t delayMs,
                              const uint16_t* params, size_t paramCount) {
    if (!_command(command, params, paramCount)) return false;
    _delay(delayMs);
    return _readResponse(words, count);
}

bool SGP40Minimal::_measureRaw(uint16_t rhTicks, uint16_t tTicks, uint16_t& raw) {
    const uint16_t params[2] = {rhTicks, tTicks};
    uint16_t w;
    if (!_readWords(CMD_MEASURE_RAW, &w, 1, MEASURE_MS, params, 2)) return false;
    raw = w;
    return true;
}

// --- Minimal API ---

bool SGP40Minimal::init() {
    _error = 0;
    uint16_t w[3];
    return _readWords(CMD_GET_SERIAL_NUMBER, w, 3, SHORT_MS);
}

bool SGP40Minimal::read(SGP40Measurement& out) {
    uint16_t raw;
    if (!_measureRaw(_rhTicks, _tTicks, raw)) return false;
    out.voc_raw = raw;
    out.voc_index = _algorithm.process(raw);
    return true;
}

// --- Full API ---

bool SGP40Full::read_raw(uint16_t& raw) { return _measureRaw(_rhTicks, _tTicks, raw); }

bool SGP40Full::read_raw(uint16_t& raw, float humidityRh, float temperatureC) {
    uint16_t rh, t;
    compensation_ticks(humidityRh, temperatureC, rh, t);
    return _measureRaw(rh, t, raw);
}

bool SGP40Full::read_voc_index(int32_t& index) {
    uint16_t raw;
    if (!_measureRaw(_rhTicks, _tTicks, raw)) return false;
    index = _algorithm.process(raw);
    return true;
}

bool SGP40Full::read_voc_index(int32_t& index, float humidityRh, float temperatureC) {
    uint16_t raw;
    if (!read_raw(raw, humidityRh, temperatureC)) return false;
    index = _algorithm.process(raw);
    return true;
}

void SGP40Full::set_compensation(float humidityRh, float temperatureC) {
    compensation_ticks(humidityRh, temperatureC, _rhTicks, _tTicks);
}

void SGP40Full::clear_compensation() {
    _rhTicks = 0x8000;
    _tTicks = 0x6666;
}

bool SGP40Full::self_test(bool& passed) {
    uint16_t w;
    if (!_readWords(CMD_SELF_TEST, &w, 1, SELF_TEST_MS)) return false;
    passed = (w >> 8) == SELF_TEST_PASSED;
    return true;
}

bool SGP40Full::heater_off() {
    if (!_command(CMD_HEATER_OFF)) return false;
    _delay(SHORT_MS);
    return true;
}

bool SGP40Full::serial_number(uint64_t& serial) {
    uint16_t w[3];
    if (!_readWords(CMD_GET_SERIAL_NUMBER, w, 3, SHORT_MS)) return false;
    serial = ((uint64_t)w[0] << 32) | ((uint64_t)w[1] << 16) | w[2];
    return true;
}

bool SGP40Full::soft_reset(Connection& generalCall) {
    const uint8_t b = GENERAL_CALL_RESET;
    generalCall.write(&b, 1);
    if (!generalCall.ok()) return _fail(ERR_BUS);
    _delay(RESET_MS);
    _algorithm.reset();
    return true;
}

int32_t SGP40Full::read_word(uint16_t command) {
    uint16_t w;
    return _readWords(command, &w, 1, MEASURE_MS) ? (int32_t)w : -1;
}

bool SGP40Full::write_command(uint16_t command, const uint8_t* data, size_t len) {
    if ((len & 1) || len > 2 * MAX_WORDS || (len && !data)) return _fail(ERR_ARG);
    uint16_t w[MAX_WORDS];
    for (size_t i = 0; i < len / 2; i++) w[i] = (uint16_t)((data[2 * i] << 8) | data[2 * i + 1]);
    if (!_command(command, w, len / 2)) return false;
    _delay(SHORT_MS);
    return true;
}
