#include "SX1272.h"
#include <math.h>

#if defined(__linux__)
#include <time.h>
#include <unistd.h>
uint32_t _SX1272Base::_millis() {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint32_t)(ts.tv_sec * 1000UL + ts.tv_nsec / 1000000L);
}
void _SX1272Base::_delay_ms(uint32_t ms) { usleep(ms * 1000UL); }
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
uint32_t _SX1272Base::_millis() { return (uint32_t)k_uptime_get(); }
void _SX1272Base::_delay_ms(uint32_t ms) { k_msleep(ms); }
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#include <esp_timer.h>
uint32_t _SX1272Base::_millis() { return (uint32_t)(esp_timer_get_time() / 1000ULL); }
void _SX1272Base::_delay_ms(uint32_t ms) {
    TickType_t ticks = pdMS_TO_TICKS(ms);
    vTaskDelay(ticks ? ticks : 1);
}
#elif __has_include(<stm32f4xx_hal.h>)
#include <stm32f4xx_hal.h>
uint32_t _SX1272Base::_millis() { return HAL_GetTick(); }
void _SX1272Base::_delay_ms(uint32_t ms) { HAL_Delay(ms); }
#elif __has_include(<pico/time.h>)
#include <pico/time.h>
uint32_t _SX1272Base::_millis() { return to_ms_since_boot(get_absolute_time()); }
void _SX1272Base::_delay_ms(uint32_t ms) { sleep_ms(ms); }
#else
#include <Arduino.h>
uint32_t _SX1272Base::_millis() { return millis(); }
void _SX1272Base::_delay_ms(uint32_t ms) { delay(ms); }
#endif

// Out-of-class definitions for ODR-used static constexpr members; required
// before C++17 (AVR Arduino builds as C++11), redundant but valid after.
constexpr uint32_t _SX1272Base::FREQ_MIN_HZ;
constexpr uint32_t _SX1272Base::FREQ_MAX_HZ;
constexpr uint8_t _SX1272Base::SOURCE_RX_TIMEOUT;
constexpr uint8_t _SX1272Base::SOURCE_RX_DONE;
constexpr uint8_t _SX1272Base::SOURCE_PAYLOAD_CRC_ERROR;
constexpr uint8_t _SX1272Base::SOURCE_VALID_HEADER;
constexpr uint8_t _SX1272Base::SOURCE_TX_DONE;
constexpr uint8_t _SX1272Base::SOURCE_CAD_DONE;
constexpr uint8_t _SX1272Base::SOURCE_FHSS_CHANGE_CH;
constexpr uint8_t _SX1272Base::SOURCE_CAD_DETECTED;

_SX1272Base* _SX1272Base::_activeInstance = nullptr;

_SX1272Base::_SX1272Base(Connection& connection, uint32_t frequency_hz, bool pa_boost,
                         uint8_t max_sf, OutputPin* reset_pin)
    : _connection(connection), _reset_pin(reset_pin), _frequency_hz(frequency_hz),
      _max_sf(max_sf), _pa_boost(pa_boost) {
    if (frequency_hz < FREQ_MIN_HZ || frequency_hz > FREQ_MAX_HZ) return;
    if (_reset_pin) _pulse_reset();
    else            _delay_ms(10);       // power-on reset
    _valid = _init_registers();
}

// -- register access ---------------------------------------------------------

void _SX1272Base::_write_reg(uint8_t reg, uint8_t value) {
    uint8_t buf[2] = { (uint8_t)(reg | 0x80), value };
    _connection.write(buf, 2);
}

uint8_t _SX1272Base::_read_reg(uint8_t reg) {
    uint8_t addr = reg & 0x7F;
    uint8_t value = 0;
    _connection.write_read(&addr, 1, &value, 1);
    return value;
}

void _SX1272Base::_burst_write(uint8_t reg, const uint8_t* data, size_t len) {
    uint8_t buf[256];
    buf[0] = reg | 0x80;
    for (size_t i = 0; i < len; i++) buf[1 + i] = data[i];
    _connection.write(buf, len + 1);
}

void _SX1272Base::_burst_read(uint8_t reg, uint8_t* buf, size_t len) {
    uint8_t addr = reg & 0x7F;
    _connection.write_read(&addr, 1, buf, len);
}

// -- initialisation ----------------------------------------------------------

void _SX1272Base::_pulse_reset() {
    // RESET is active high: drive high for >= 100 us, release, wait 5 ms.
    _reset_pin->set(true);
    _delay_ms(1);
    _reset_pin->set(false);
    _delay_ms(5);
}

bool _SX1272Base::_init_registers() {
    if (_read_reg(REG_VERSION) != EXPECTED_VERSION) return false;
    // LongRangeMode is writable only in SLEEP.
    _write_reg(REG_OP_MODE, 0x00);
    _write_reg(REG_OP_MODE, LORA | MODE_SLEEP);
    _write_frequency(_frequency_hz);
    _write_reg(REG_FIFO_TX_BASE, 0x00);
    _write_reg(REG_FIFO_RX_BASE, 0x00);
    _write_reg(REG_LNA, 0x23);

    _sf = 7;
    _bw_code = 0;
    _bw_khz = 125;
    _cr_code = 1;
    _crc_on = true;
    _implicit_length = 0;
    _preamble = 8;
    _symb_timeout = 0x64;
    _ldro = 0;
    _write_modem_config();
    _write_reg(REG_SYMB_TIMEOUT, (uint8_t)(_symb_timeout & 0xFF));
    _write_reg(REG_PREAMBLE_MSB, 0x00);
    _write_reg(REG_PREAMBLE_LSB, 0x08);
    _write_reg(REG_PAYLOAD_LENGTH, 0x01);
    _write_reg(REG_MAX_PAYLOAD_LEN, 0xFF);
    _write_reg(REG_HOP_PERIOD, 0x00);
    _write_reg(REG_SYNC_WORD, 0x12);
    // AutomaticIFOn (bit 7) must be cleared after every reset.
    _write_reg(REG_DETECT_OPTIMIZE, (uint8_t)((_read_reg(REG_DETECT_OPTIMIZE) & 0x78) | 0x03));
    _write_reg(REG_DETECT_THRESH, 0x0A);
    _write_reg(REG_INVERT_IQ, 0x27);
    _write_reg(REG_INVERT_IQ2, 0x1D);
    _write_tx_power(_pa_boost ? 17 : 14, _pa_boost);
    _write_reg(REG_IRQ_FLAGS_MASK, 0x00);
    _write_reg(REG_IRQ_FLAGS, 0xFF);
    _write_reg(REG_OP_MODE, LORA | MODE_STANDBY);
    return true;
}

void _SX1272Base::_write_modem_config() {
    _write_reg(REG_MODEM_CONFIG_1,
               (uint8_t)((_bw_code << 6) | (_cr_code << 3) | (_implicit_length ? 0x04 : 0x00) |
                         (_crc_on ? 0x02 : 0x00) | _ldro));
    _write_reg(REG_MODEM_CONFIG_2,
               (uint8_t)((_sf << 4) | 0x04 | ((_symb_timeout >> 8) & 0x03)));
}

bool _SX1272Base::reset() {
    if (!_reset_pin) return false;
    _pulse_reset();
    _valid = _init_registers();
    return _valid;
}

// -- frequency and power -----------------------------------------------------

void _SX1272Base::_write_frequency(uint32_t frequency_hz) {
    uint32_t frf = (uint32_t)((((uint64_t)frequency_hz << 19) + FXOSC / 2) / FXOSC);
    _write_reg(REG_FRF_MSB, (uint8_t)(frf >> 16));
    _write_reg(REG_FRF_MID, (uint8_t)(frf >> 8));
    _write_reg(REG_FRF_LSB, (uint8_t)frf);
}

bool _SX1272Base::set_frequency(uint32_t frequency_hz) {
    if (frequency_hz < FREQ_MIN_HZ || frequency_hz > FREQ_MAX_HZ) return false;
    standby();
    _write_frequency(frequency_hz);
    _frequency_hz = frequency_hz;
    return true;
}

void _SX1272Base::_write_tx_power(int8_t power_dbm, bool pa_boost) {
    if (pa_boost) {
        if (power_dbm >= 20) {
            _write_reg(REG_PA_DAC, 0x87);
            _write_reg(REG_OCP, 0x3B);
            _write_reg(REG_PA_CONFIG, 0x80 | 0x0F);
        } else {
            if (power_dbm > 17) power_dbm = 17;
            if (power_dbm < 2) power_dbm = 2;
            _write_reg(REG_PA_DAC, 0x84);
            _write_reg(REG_OCP, 0x2B);
            _write_reg(REG_PA_CONFIG, (uint8_t)(0x80 | (power_dbm - 2)));
        }
    } else {
        if (power_dbm > 14) power_dbm = 14;
        if (power_dbm < -1) power_dbm = -1;
        _write_reg(REG_PA_DAC, 0x84);
        _write_reg(REG_OCP, 0x2B);
        _write_reg(REG_PA_CONFIG, (uint8_t)(power_dbm + 1));
    }
}

void _SX1272Base::set_tx_power(int8_t power_dbm) {
    _write_tx_power(power_dbm, _pa_boost);
}

void _SX1272Base::set_tx_power(int8_t power_dbm, bool pa_boost) {
    _write_tx_power(power_dbm, pa_boost);
    _pa_boost = pa_boost;
}

// -- modem configuration -----------------------------------------------------

bool _SX1272Base::configure(uint8_t sf, uint16_t bandwidth_khz, uint8_t coding_rate,
                            bool crc, uint8_t implicit_length) {
    uint8_t bw_code;
    if      (bandwidth_khz == 125) bw_code = 0;
    else if (bandwidth_khz == 250) bw_code = 1;
    else if (bandwidth_khz == 500) bw_code = 2;
    else return false;
    if (sf < 6 || sf > _max_sf) return false;
    if (coding_rate < 5 || coding_rate > 8) return false;
    if (sf == 6 && implicit_length == 0) return false;

    standby();
    _sf = sf;
    _bw_code = bw_code;
    _bw_khz = bandwidth_khz;
    _cr_code = (uint8_t)(coding_rate - 4);
    _crc_on = crc;
    _implicit_length = implicit_length;
    // LowDataRateOptimize when T_sym = 2^SF / BW >= 16 ms.
    _ldro = ((1UL << sf) >= 16UL * bandwidth_khz) ? 1 : 0;
    _write_modem_config();
    uint8_t detect = (uint8_t)(_read_reg(REG_DETECT_OPTIMIZE) & 0x78);
    if (sf == 6) {
        _write_reg(REG_DETECT_OPTIMIZE, (uint8_t)(detect | 0x05));
        _write_reg(REG_DETECT_THRESH, 0x0C);
    } else {
        _write_reg(REG_DETECT_OPTIMIZE, (uint8_t)(detect | 0x03));
        _write_reg(REG_DETECT_THRESH, 0x0A);
    }
    if (implicit_length) _write_reg(REG_PAYLOAD_LENGTH, implicit_length);
    return true;
}

bool _SX1272Base::set_preamble_length(uint16_t symbols) {
    if (symbols < 6) return false;
    _write_reg(REG_PREAMBLE_MSB, (uint8_t)(symbols >> 8));
    _write_reg(REG_PREAMBLE_LSB, (uint8_t)symbols);
    _preamble = symbols;
    return true;
}

void _SX1272Base::set_sync_word(uint8_t sync_word) {
    _write_reg(REG_SYNC_WORD, sync_word);
}

void _SX1272Base::set_invert_iq(bool rx, bool tx) {
    _write_reg(REG_INVERT_IQ, (uint8_t)(0x26 | (tx ? 0x00 : 0x01) | (rx ? 0x40 : 0x00)));
    _write_reg(REG_INVERT_IQ2, (rx || tx) ? 0x19 : 0x1D);
}

float _SX1272Base::_symbol_time_s() const {
    return (float)(1UL << _sf) / ((float)_bw_khz * 1000.0f);
}

float _SX1272Base::time_on_air(uint8_t length) const {
    int32_t sf = _sf;
    int32_t ih = _implicit_length ? 1 : 0;
    int32_t crc = _crc_on ? 1 : 0;
    int32_t num = 8 * (int32_t)length - 4 * sf + 28 + 16 * crc - 20 * ih;
    int32_t den = 4 * (sf - 2 * (int32_t)_ldro);
    int32_t blocks = num > 0 ? (num + den - 1) / den : 0;
    int32_t n_pay = 8 + blocks * (_cr_code + 4);
    return ((float)_preamble + 4.25f + (float)n_pay) * _symbol_time_s();
}

// -- mode helpers ------------------------------------------------------------

void _SX1272Base::standby() { _write_reg(REG_OP_MODE, LORA | MODE_STANDBY); }
void _SX1272Base::sleep()   { _write_reg(REG_OP_MODE, LORA | MODE_SLEEP); }
uint8_t _SX1272Base::version() { return _read_reg(REG_VERSION); }

void _SX1272Base::_start_operation(uint8_t dio0) {
    standby();
    _write_reg(REG_IRQ_FLAGS, 0xFF);
    _write_reg(REG_DIO_MAPPING_1, dio0);
    _rx_pending = false;
}

// -- send --------------------------------------------------------------------

bool _SX1272Base::send(const uint8_t* data, size_t len) {
    if (len < 1 || len > 255) return false;
    if (_implicit_length && len != _implicit_length) return false;

    _start_operation(DIO0_TX_DONE);
    _write_reg(REG_FIFO_ADDR_PTR, 0x00);
    _burst_write(REG_FIFO, data, len);
    _write_reg(REG_PAYLOAD_LENGTH, (uint8_t)len);
    _write_reg(REG_OP_MODE, LORA | MODE_TX);

    uint32_t limit = (uint32_t)(2000.0f * time_on_air((uint8_t)len)) + 100;
    uint32_t start = _millis();
    while (!(_read_reg(REG_IRQ_FLAGS) & SOURCE_TX_DONE)) {
        if (_millis() - start > limit) {
            standby();
            return false;
        }
        _delay_ms(1);
    }
    _write_reg(REG_IRQ_FLAGS, SOURCE_TX_DONE);
    standby();
    return true;
}

// -- receive -----------------------------------------------------------------

bool _SX1272Base::receive(uint8_t* buf, size_t& len, uint32_t timeout_ms) {
    return _receive(buf, len, timeout_ms, false);
}

bool _SX1272Base::receive(uint8_t* buf, size_t& len, uint32_t timeout_ms, bool use_interrupt) {
    if (use_interrupt && !_connection.intPin()) { len = 0; return false; }
    return _receive(buf, len, timeout_ms, use_interrupt);
}

bool _SX1272Base::_receive(uint8_t* buf, size_t& len, uint32_t timeout_ms, bool use_pin) {
    len = 0;
    _start_operation(DIO0_RX_DONE);
    float t_sym_ms = _symbol_time_s() * 1000.0f;
    uint32_t symbols = (uint32_t)ceilf((float)timeout_ms / t_sym_ms);
    if (symbols < 4) symbols = 4;
    if (symbols > 1023) symbols = 1023;
    _symb_timeout = (uint16_t)symbols;
    _write_reg(REG_MODEM_CONFIG_2, (uint8_t)((_sf << 4) | 0x04 | ((symbols >> 8) & 0x03)));
    _write_reg(REG_SYMB_TIMEOUT, (uint8_t)(symbols & 0xFF));
    _write_reg(REG_FIFO_ADDR_PTR, 0x00);
    if (_implicit_length) _write_reg(REG_PAYLOAD_LENGTH, _implicit_length);
    _write_reg(REG_OP_MODE, LORA | MODE_RX_SINGLE);

    InputPin* pin = use_pin ? _connection.intPin() : nullptr;
    uint32_t guard = timeout_ms + (uint32_t)(1000.0f * time_on_air(255)) + 1;
    uint32_t start = _millis();
    while (true) {
        uint8_t flags = _read_reg(REG_IRQ_FLAGS);
        // Only RxDone is mapped to DIO0; a timeout shows in the register.
        if (pin && !pin->isHigh()) flags &= SOURCE_RX_TIMEOUT;
        if (flags & SOURCE_RX_DONE) {
            _write_reg(REG_IRQ_FLAGS, 0xFF);
            if (flags & SOURCE_PAYLOAD_CRC_ERROR) return false;
            return _read_payload(buf, len);
        }
        if (flags & SOURCE_RX_TIMEOUT) {
            _write_reg(REG_IRQ_FLAGS, SOURCE_RX_TIMEOUT);
            if (_millis() - start >= timeout_ms) return false;
            // Timeout longer than 1023 symbols: arm RXSINGLE again.
            _write_reg(REG_FIFO_ADDR_PTR, 0x00);
            _write_reg(REG_OP_MODE, LORA | MODE_RX_SINGLE);
        }
        if (_millis() - start > guard) {
            standby();
            return false;
        }
        _delay_ms(1);
    }
}

bool _SX1272Base::_read_payload(uint8_t* buf, size_t& len) {
    uint8_t current = _read_reg(REG_FIFO_RX_CURRENT);
    _write_reg(REG_FIFO_ADDR_PTR, current);
    uint8_t n = _read_reg(REG_RX_NB_BYTES);
    if (n) _burst_read(REG_FIFO, buf, n);
    len = n;
    return true;
}

bool _SX1272Base::receive_continuous() {
    _start_operation(DIO0_RX_DONE);
    _write_reg(REG_FIFO_ADDR_PTR, 0x00);
    if (_implicit_length) _write_reg(REG_PAYLOAD_LENGTH, _implicit_length);
    _write_reg(REG_OP_MODE, LORA | MODE_RX_CONT);
    return true;
}

bool _SX1272Base::read_packet(uint8_t* buf, size_t& len) {
    len = 0;
    uint8_t flags = _read_reg(REG_IRQ_FLAGS);
    if (!(flags & SOURCE_RX_DONE) && !_rx_pending) return false;
    _rx_pending = false;
    if (flags) _write_reg(REG_IRQ_FLAGS, flags);
    if (flags & SOURCE_PAYLOAD_CRC_ERROR) return false;
    return _read_payload(buf, len);
}

void _SX1272Base::stop_receive() { standby(); }

// -- CAD ---------------------------------------------------------------------

bool _SX1272Base::channel_active() {
    _timed_out = false;
    _start_operation(DIO0_CAD_DONE);
    _write_reg(REG_OP_MODE, LORA | MODE_CAD);
    uint32_t limit = 100 + (uint32_t)(8000.0f * _symbol_time_s());
    uint32_t start = _millis();
    uint8_t flags;
    while (!((flags = _read_reg(REG_IRQ_FLAGS)) & SOURCE_CAD_DONE)) {
        if (_millis() - start > limit) {
            standby();
            _timed_out = true;
            return false;
        }
        _delay_ms(1);
    }
    _write_reg(REG_IRQ_FLAGS, SOURCE_CAD_DONE | SOURCE_CAD_DETECTED);
    standby();
    return (flags & SOURCE_CAD_DETECTED) != 0;
}

// -- measurements ------------------------------------------------------------

float _SX1272Base::rssi() {
    return -139.0f + (float)_read_reg(REG_RSSI);
}

float _SX1272Base::last_packet_snr() {
    return (float)(int8_t)_read_reg(REG_PKT_SNR) / 4.0f;
}

float _SX1272Base::last_packet_rssi() {
    float raw = (float)_read_reg(REG_PKT_RSSI);
    float snr = last_packet_snr();
    return snr < 0 ? -139.0f + raw + snr : -139.0f + raw;
}

// -- interrupt ---------------------------------------------------------------

uint8_t _SX1272Base::poll_interrupt() {
    uint8_t flags = _read_reg(REG_IRQ_FLAGS);
    if (flags) {
        _write_reg(REG_IRQ_FLAGS, flags);
        if (flags & SOURCE_RX_DONE) _rx_pending = !(flags & SOURCE_PAYLOAD_CRC_ERROR);
    }
    return flags;
}

void _SX1272Base::on_interrupt(void (*callback)(uint8_t status)) {
    _callback = callback;
    _int_pin = _connection.intPin();
    _activeInstance = this;
    if (_int_pin) _int_pin->onEdge(&_SX1272Base::_edge_trampoline, InputPin::kRising);
}

void _SX1272Base::off_interrupt() {
    if (_int_pin) _int_pin->offEdge(&_SX1272Base::_edge_trampoline);
    _int_pin = nullptr;
    _callback = nullptr;
    if (_activeInstance == this) _activeInstance = nullptr;
}

void _SX1272Base::_edge_trampoline() {
    if (_activeInstance) _activeInstance->_handle_edge();
}

void _SX1272Base::_handle_edge() {
    uint8_t status = poll_interrupt();
    if (status && _callback) _callback(status);
}
