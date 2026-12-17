#include "BMP085.h"
#include <stdlib.h>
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

BMP085Minimal::BMP085Minimal(RegisterConnection& connection)
    : _connection(connection) {
    _read_calibration();
}

void BMP085Minimal::_read_calibration() {
    uint8_t buf[22];
    _connection.read(REG_CAL_START, buf, 22);

    _ac1 = (int16_t)((buf[0] << 8) | buf[1]);
    _ac2 = (int16_t)((buf[2] << 8) | buf[3]);
    _ac3 = (int16_t)((buf[4] << 8) | buf[5]);
    _ac4 = (uint16_t)((buf[6] << 8) | buf[7]);
    _ac5 = (uint16_t)((buf[8] << 8) | buf[9]);
    _ac6 = (uint16_t)((buf[10] << 8) | buf[11]);
    _b1  = (int16_t)((buf[12] << 8) | buf[13]);
    _b2  = (int16_t)((buf[14] << 8) | buf[15]);
    _mb  = (int16_t)((buf[16] << 8) | buf[17]);
    _mc  = (int16_t)((buf[18] << 8) | buf[19]);
    _md  = (int16_t)((buf[20] << 8) | buf[21]);

    if (_ac1 == 0 || (uint16_t)_ac1 == 0xFFFF ||
        _ac2 == 0 || (uint16_t)_ac2 == 0xFFFF ||
        _ac3 == 0 || (uint16_t)_ac3 == 0xFFFF ||
        _ac4 == 0 || _ac4 == 0xFFFF ||
        _ac5 == 0 || _ac5 == 0xFFFF ||
        _ac6 == 0 || _ac6 == 0xFFFF ||
        _b1  == 0 || (uint16_t)_b1 == 0xFFFF ||
        _b2  == 0 || (uint16_t)_b2 == 0xFFFF ||
        _mb  == 0 || (uint16_t)_mb == 0xFFFF ||
        _mc  == 0 || (uint16_t)_mc == 0xFFFF ||
        _md  == 0 || (uint16_t)_md == 0xFFFF) {
        _initialized = false;
        return;
    }
}

void BMP085Minimal::_write_reg(uint8_t reg, uint8_t value) {
    _connection.write(reg, &value, 1);
}

uint16_t BMP085Minimal::_read_raw_temp() {
    _write_reg(REG_CTRL_MEAS, CMD_TEMP);
    delay(CONV_TIME_TEMP * 1000);
    uint8_t buf[2];
    _connection.read(REG_OUT_MSB, buf, 2);
    return ((uint16_t)buf[0] << 8) | buf[1];
}

uint32_t BMP085Minimal::_read_raw_pressure() {
    uint8_t cmd = (_oss == 0) ? CMD_PRESSURE_OSS0 :
                  (_oss == 1) ? CMD_PRESSURE_OSS1 :
                  (_oss == 2) ? CMD_PRESSURE_OSS2 : CMD_PRESSURE_OSS3;
    float conv_time = (_oss == 0) ? CONV_TIME_OSS0 :
                      (_oss == 1) ? CONV_TIME_OSS1 :
                      (_oss == 2) ? CONV_TIME_OSS2 : CONV_TIME_OSS3;
    _write_reg(REG_CTRL_MEAS, cmd);
    delay(conv_time * 1000);
    uint8_t buf[3];
    _connection.read(REG_OUT_MSB, buf, 3);
    uint32_t up = (((uint32_t)buf[0] << 16) | ((uint32_t)buf[1] << 8) | buf[2]) >> (8 - _oss);
    return up;
}

int32_t BMP085Minimal::_compensate_temp(int32_t ut) {
    int32_t x1 = ((ut - (int32_t)_ac6) * (int32_t)_ac5) >> 15;
    int32_t x2 = ((int32_t)_mc << 11) / (x1 + (int32_t)_md);
    int32_t b5 = x1 + x2;
    _b5 = b5;
    return b5;
}

int32_t BMP085Minimal::_compensate_pressure(int32_t up) {
    int32_t oss = (int32_t)_oss;
    int32_t b6 = _b5 - 4000;
    int32_t x1 = ((int32_t)_b2 * ((b6 * b6) >> 12)) >> 11;
    int32_t x2 = ((int32_t)_ac2 * b6) >> 11;
    int32_t x3 = x1 + x2;
    int32_t b3 = (((((int32_t)_ac1 * 4) + x3) << oss) + 2) >> 2;
    x1 = ((int32_t)_ac3 * b6) >> 13;
    x2 = ((int32_t)_b1 * ((b6 * b6) >> 12)) >> 16;
    x3 = ((x1 + x2) + 2) >> 2;
    uint32_t b4 = ((uint32_t)_ac4 * ((uint32_t)(x3 + 32768))) >> 15;
    uint32_t b7 = ((uint32_t)(up - b3)) * ((uint32_t)(50000 >> oss));

    int32_t p;
    if (b7 < 0x80000000) {
        p = (int32_t)(((uint32_t)(b7 * 2)) / b4);
    } else {
        p = (int32_t)(((b7 / (int32_t)b4) * 2));
    }

    x1 = (p >> 8) * (p >> 8);
    x1 = (x1 * 3038) >> 16;
    x2 = (-7357 * p) >> 16;
    p = p + ((x1 + x2 + 3791) >> 4);

    return p;
}

float BMP085Minimal::temperature() {
    if (!_initialized) { return NAN; }
    uint16_t ut = _read_raw_temp();
    int32_t b5 = _compensate_temp(ut);
    // Datasheet formula is T = ((B5+8) >> 4) / 10.0 - an integer right-shift
    // (truncating), THEN a float divide. Dividing (b5+8) by 160.0f directly
    // is not equivalent: it skips the truncation the shift performs whenever
    // (b5+8) isn't a multiple of 16, silently rounding up instead of down.
    return (float)((b5 + 8) >> 4) / 10.0f;
}

float BMP085Minimal::pressure() {
    if (!_initialized) { return NAN; }
    uint16_t ut = _read_raw_temp();
    int32_t b5 = _compensate_temp(ut);
    (void)b5;
    uint32_t up = _read_raw_pressure();
    int32_t p_pa = _compensate_pressure((int32_t)up);
    return (float)p_pa;
}

// BMP085Full

BMP085Full::BMP085Full(RegisterConnection& connection, uint8_t oss)
    : BMP085Minimal(connection) {
    _oss = oss & 0x03;
}

uint8_t BMP085Full::oversampling() {
    return _oss;
}

void BMP085Full::set_oversampling(uint8_t oss) {
    _oss = oss & 0x03;
}

float BMP085Full::altitude(float sea_level_pa) {
    if (!_initialized) { return NAN; }
    float p = pressure();
    return 44330.0f * (1.0f - powf(p / sea_level_pa, 0.1903f));
}

float BMP085Full::sea_level_pressure(float altitude_m) {
    if (!_initialized) { return NAN; }
    float p = pressure();
    return p / powf(1.0f - ((float)altitude_m / 44330.0f), 5.255f);
}

uint8_t BMP085Full::chip_id() {
    uint8_t buf[1];
    _connection.read(REG_ID, buf, 1);
    return buf[0];
}

void BMP085Full::reset() {
    _write_reg(REG_SOFT_RESET, SOFT_RESET_CMD);
    delay(10);
    _read_calibration();
}