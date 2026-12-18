#include "ENS160.h"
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

ENS160Minimal::ENS160Minimal(RegisterConnection& connection)
    : _connection(connection) {
    { uint8_t v = OPMODE_IDLE; _connection.write(REG_OPMODE, &v, 1); }
    delay(1);
    uint16_t part_id = _read_reg_le16(REG_PART_ID);
    if (part_id != PART_ID_EXPECTED) {
        _initialized = false;
        return;
    }
    { uint8_t v = OPMODE_STANDARD; _connection.write(REG_OPMODE, &v, 1); }
}

void ENS160Minimal::_write_reg_le16(uint8_t reg, uint16_t value) {
    uint8_t buf[2] = { (uint8_t)(value & 0xFF), (uint8_t)((value >> 8) & 0xFF) };
    _connection.write(reg, buf, 2);
}

uint16_t ENS160Minimal::_read_reg_le16(uint8_t reg) {
    uint8_t buf[2];
    _connection.read(reg, buf, 2);
    return (uint16_t)buf[0] | ((uint16_t)buf[1] << 8);
}

uint8_t ENS160Minimal::_read_device_status() {
    uint8_t buf[1];
    _connection.read(REG_DEVICE_STATUS, buf, 1);
    return buf[0];
}

bool ENS160Minimal::_wait_for_new_data(uint32_t timeout_ms) {
    uint32_t elapsed_ms = 0;
    while (true) {
        uint8_t status = _read_device_status();
        if (status & 0x02) {
            return true;
        }
        if (elapsed_ms >= timeout_ms) {
            return false;
        }
        delay(10);
        elapsed_ms += 10;
    }
}

uint8_t ENS160Minimal::status() {
    uint8_t status = _read_device_status();
    return (status >> 2) & 0x03;
}

bool ENS160Minimal::read_air_quality(uint8_t& aqi, float& tvoc_ppb, float& eco2_ppm) {
    if (!_initialized) { return false; }
    if (!_wait_for_new_data()) {
        return false;
    }
    uint8_t status = _read_device_status();
    uint8_t validity = (status >> 2) & 0x03;
    if (validity != 0) {
        return false;
    }
    uint8_t data[5];
    _connection.read(REG_DATA_AQI, data, 5);
    aqi = data[0] & 0x07;
    uint16_t tvoc_raw = (uint16_t)data[1] | ((uint16_t)data[2] << 8);
    uint16_t eco2_raw = (uint16_t)data[3] | ((uint16_t)data[4] << 8);
    tvoc_ppb = (float)tvoc_raw;
    eco2_ppm = (float)eco2_raw;
    return true;
}

// ENS160Full

ENS160Full::ENS160Full(RegisterConnection& connection)
    : ENS160Minimal(connection) {
}

void ENS160Full::set_compensation(float temp_celsius, float rh_percent) {
    uint16_t temp_raw = (uint16_t)((temp_celsius + 273.15f) * 64.0f);
    uint16_t rh_raw = (uint16_t)(rh_percent * 512.0f);
    _write_reg_le16(REG_TEMP_IN, temp_raw);
    _write_reg_le16(REG_RH_IN, rh_raw);
}

bool ENS160Full::read_air_quality_with_validity(uint8_t& aqi, float& tvoc_ppb, float& eco2_ppm, uint8_t& validity) {
    if (!_initialized) { return false; }
    if (!_wait_for_new_data()) return false;
    uint8_t data[6];
    _connection.read(REG_DEVICE_STATUS, data, 6);
    if (!_connection.ok()) return false;
    uint8_t flag = (data[0] >> 2) & 0x03;
    if (flag == 3) return false;
    validity = flag;
    aqi = data[1] & 0x07;
    tvoc_ppb = (float)((uint16_t)data[2] | ((uint16_t)data[3] << 8));
    eco2_ppm = (float)((uint16_t)data[4] | ((uint16_t)data[5] << 8));
    return true;
}

float ENS160Full::read_tvoc() {
    if (!_initialized) { return NAN; }
    _wait_for_new_data();
    return (float)_read_reg_le16(REG_DATA_TVOC);
}

float ENS160Full::read_eco2() {
    if (!_initialized) { return NAN; }
    _wait_for_new_data();
    return (float)_read_reg_le16(REG_DATA_ECO2);
}

uint8_t ENS160Full::read_aqi() {
    if (!_initialized) { return 0; }
    _wait_for_new_data();
    uint8_t data[1];
    _connection.read(REG_DATA_AQI, data, 1);
    return data[0] & 0x07;
}

float ENS160Full::read_ethanol() {
    if (!_initialized) { return NAN; }
    _wait_for_new_data();
    return (float)_read_reg_le16(REG_DATA_TVOC);
}

float ENS160Full::read_raw_resistance(uint8_t sensor) {
    if (!_initialized) { return NAN; }
    uint8_t offset = (sensor == 1) ? 0 : (sensor == 4) ? 6 : 0;
    uint16_t raw = _read_reg_le16(REG_GPR_READ + offset);
    return powf(2.0f, (float)raw / 2048.0f);
}

void ENS160Full::read_compensation_actuals(float& temp_celsius, float& rh_percent) {
    if (!_initialized) { temp_celsius = rh_percent = NAN; return; }
    uint8_t data[4];
    _connection.read(REG_DATA_T, data, 4);
    uint16_t temp_raw = (uint16_t)data[0] | ((uint16_t)data[1] << 8);
    uint16_t rh_raw = (uint16_t)data[2] | ((uint16_t)data[3] << 8);
    temp_celsius = ((float)temp_raw / 64.0f) - 273.15f;
    rh_percent = (float)rh_raw / 512.0f;
}

void ENS160Full::get_firmware_version(uint8_t& major, uint8_t& minor, uint8_t& release) {
    { uint8_t v = OPMODE_IDLE; _connection.write(REG_OPMODE, &v, 1); }
    delay(1);
    { uint8_t v = 0x0E; _connection.write(REG_COMMAND, &v, 1); }
    delay(1);
    uint8_t data[3];
    _connection.read(REG_GPR_READ + 4, data, 3);
    major = data[0];
    minor = data[1];
    release = data[2];
    { uint8_t v = OPMODE_STANDARD; _connection.write(REG_OPMODE, &v, 1); }
}

void ENS160Full::configure_interrupt(bool enabled, bool active_high, bool push_pull, bool on_data, bool on_gpr) {
    uint8_t config = 0;
    if (enabled) config |= 0x01;
    if (on_data) config |= 0x02;
    if (on_gpr) config |= 0x08;
    if (push_pull) config |= 0x20;
    if (active_high) config |= 0x40;
    { uint8_t v = config; _connection.write(REG_CONFIG, &v, 1); }
}

void ENS160Full::sleep() {
    { uint8_t v = OPMODE_DEEP_SLEEP; _connection.write(REG_OPMODE, &v, 1); }
}

void ENS160Full::wake() {
    { uint8_t v = OPMODE_IDLE; _connection.write(REG_OPMODE, &v, 1); }
    delay(1);
    { uint8_t v = OPMODE_STANDARD; _connection.write(REG_OPMODE, &v, 1); }
}
