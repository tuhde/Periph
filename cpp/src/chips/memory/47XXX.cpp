#include "47XXX.h"

#ifdef __linux__
#include <unistd.h>
static void periph_delay_ms(unsigned ms) { usleep(ms * 1000); }
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
static void periph_delay_ms(unsigned ms) { k_sleep(K_MSEC(ms)); }
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
static void periph_delay_ms(unsigned ms) { vTaskDelay(pdMS_TO_TICKS(ms)); }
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

// --- Minimal ---

EERAM47XXXMinimal::EERAM47XXXMinimal(RegisterConnection& connection, uint16_t size)
    : _connection(connection), _size(size == 2048 ? 2048 : 512) {}

uint8_t EERAM47XXXMinimal::read_byte(uint16_t address) {
    if (address >= _size) return 0;
    uint8_t val = 0;
    _connection.read(address, &val, 1);
    return val;
}

bool EERAM47XXXMinimal::write_byte(uint16_t address, uint8_t value) {
    if (address >= _size) return false;
    _connection.write(address, &value, 1);
    return true;
}

// --- Full ---

EERAM47XXXFull::EERAM47XXXFull(RegisterConnection& connection, uint16_t size, RegisterConnection& control)
    : EERAM47XXXMinimal(connection, size), _control(control) {}

bool EERAM47XXXFull::_in_range(uint16_t address, uint32_t length) const {
    return address < _size && (uint32_t)address + length <= _size;
}

void EERAM47XXXFull::set_max_chunk(uint8_t value) {
    if (value < 1) value = 1;
    if (value > 32) value = 32;
    _max_chunk = value;
}

bool EERAM47XXXFull::read(uint16_t address, uint8_t* buf, uint16_t length) {
    if (length == 0) return address <= _size;
    if (!_in_range(address, length)) return false;
    while (length > 0) {
        uint8_t n = length > _max_chunk ? _max_chunk : (uint8_t)length;
        _connection.read(address, buf, n);
        address += n;
        buf += n;
        length -= n;
    }
    return true;
}

bool EERAM47XXXFull::write(uint16_t address, const uint8_t* data, uint16_t length) {
    if (length == 0) return address <= _size;
    if (!_in_range(address, length)) return false;
    while (length > 0) {
        uint8_t n = length > _max_chunk ? _max_chunk : (uint8_t)length;
        _connection.write(address, data, n);
        address += n;
        data += n;
        length -= n;
    }
    return true;
}

bool EERAM47XXXFull::fill(uint16_t address, uint16_t length, uint8_t value) {
    if (length == 0) return address <= _size;
    if (!_in_range(address, length)) return false;
    uint8_t chunk[32];
    for (uint8_t i = 0; i < _max_chunk; i++) chunk[i] = value;
    while (length > 0) {
        uint8_t n = length > _max_chunk ? _max_chunk : (uint8_t)length;
        _connection.write(address, chunk, n);
        address += n;
        length -= n;
    }
    return true;
}

uint8_t EERAM47XXXFull::read_status() {
    uint8_t val = 0;
    _control.read(REG_STATUS, &val, 1);
    return val;
}

void EERAM47XXXFull::_write_status(uint8_t value) {
    _control.write(REG_STATUS, &value, 1);
    periph_delay_ms(1);  // TWC <= 1 ms
}

bool EERAM47XXXFull::array_modified() { return (read_status() & AM) != 0; }

bool EERAM47XXXFull::auto_store_enabled() { return (read_status() & ASE) != 0; }

void EERAM47XXXFull::set_auto_store(bool enable) {
    uint8_t s = read_status() & (BP_MASK | ASE | EVENT);
    s = enable ? (s | ASE) : (uint8_t)(s & ~ASE);
    _write_status(s);
}

bool EERAM47XXXFull::event() { return (read_status() & EVENT) != 0; }

void EERAM47XXXFull::clear_event() {
    _write_status(read_status() & (BP_MASK | ASE));
}

uint8_t EERAM47XXXFull::block_protect() { return (read_status() & BP_MASK) >> 2; }

bool EERAM47XXXFull::set_block_protect(uint8_t bp) {
    if (bp > 7) return false;
    uint8_t s = read_status() & (ASE | EVENT);
    _write_status(s | (uint8_t)(bp << 2));
    return true;
}

void EERAM47XXXFull::store() {
    uint8_t cmd = CMD_STORE;
    _control.write(REG_COMMAND, &cmd, 1);
    periph_delay_ms(_size == 512 ? 8 : 25);
}

void EERAM47XXXFull::recall() {
    uint8_t cmd = CMD_RECALL;
    _control.write(REG_COMMAND, &cmd, 1);
    periph_delay_ms(_size == 512 ? 2 : 5);
}
