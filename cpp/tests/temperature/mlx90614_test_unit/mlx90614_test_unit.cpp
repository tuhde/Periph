#include <stdio.h>
#include <stdint.h>
#include <math.h>
#include <map>
#include <vector>
#include "I2CConnectionMock.h"
#include "MLX90614.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static bool near(float a, double b) { return fabs(a - b) < 1e-3; }

// MLX90614 model: RAM/EEPROM words, flags and a PEC on every transfer.
class SMBusMock : public I2CConnectionMock {
public:
    uint8_t sa;
    std::map<uint8_t, uint16_t> ram, eeprom;
    uint16_t flags = 0x0010;
    bool corrupt = false, stuck = false;
    std::vector<std::vector<uint8_t>> log;
    std::vector<std::pair<uint8_t, uint16_t>> eeWrites;

    explicit SMBusMock(uint8_t addr = 0x5A) : sa(addr) {
        ram = {{0x04, 0x0010}, {0x05, 0x8020}, {0x06, 0x3AD2}, {0x07, 0x3AD2}, {0x08, 0x3B00}};
        eeprom = {{0x00, 0x9993}, {0x01, 0x62E3}, {0x04, 0xFFFF}, {0x05, 0x9FB4}, {0x0E, 0xBE5A},
                  {0x1C, 0x1111}, {0x1D, 0x2222}, {0x1E, 0x3333}, {0x1F, 0x4444}};
    }

    uint16_t word(uint8_t cmd) {
        if (cmd == 0xF0) return flags;
        if (cmd < 0x20) return ram[cmd];
        return eeprom[cmd - 0x20];
    }

    bool lastIs(std::vector<uint8_t> v) { return !log.empty() && log.back() == v; }
    bool sent(std::vector<uint8_t> v) { for (auto& l : log) if (l == v) return true; return false; }

protected:
    void _write(const uint8_t* data, size_t len) override {
        log.emplace_back(data, data + len);
        if (len == 4 && data[0] >= 0x20 && data[0] < 0x40 && !stuck) {
            const uint8_t f[4] = {(uint8_t)(sa << 1), data[0], data[1], data[2]};
            if (data[3] != MLX90614Minimal::crc8(f, 4)) return;
            const uint16_t v = (uint16_t)(data[1] | (data[2] << 8));
            eeprom[data[0] - 0x20] = v;
            eeWrites.push_back({(uint8_t)(data[0] - 0x20), v});
        }
    }

    void _write_read(const uint8_t* data, size_t data_len, uint8_t* buf, size_t buf_len) override {
        log.emplace_back(data, data + data_len);
        const uint8_t cmd = data[0];
        const uint16_t w = word(cmd);
        const uint8_t f[5] = {(uint8_t)(sa << 1), cmd, (uint8_t)((sa << 1) | 1), (uint8_t)w, (uint8_t)(w >> 8)};
        uint8_t out[3] = {(uint8_t)w, (uint8_t)(w >> 8), MLX90614Minimal::crc8(f, 5)};
        if (corrupt) out[2] ^= 1;
        for (size_t i = 0; i < buf_len && i < 3; i++) buf[i] = out[i];
    }
};

class RecordingPin : public OutputPin {
public:
    std::vector<bool> levels;
    void set(bool high) override { levels.push_back(high); }
};

int main() {
    const uint8_t r[5] = {0xB4, 0x07, 0xB5, 0xD2, 0x3A};
    const uint8_t w[4] = {0xB4, 0x22, 0x07, 0xC8};
    const uint8_t s[2] = {0xB4, 0xFF};
    check_true(MLX90614Minimal::crc8(r, 5) == 0x30, "pec_read_example");
    check_true(MLX90614Minimal::crc8(w, 4) == 0x48, "pec_write_example");
    check_true(MLX90614Minimal::crc8(s, 2) == 0xE8, "pec_sleep_example");

    SMBusMock m;
    MLX90614Minimal sensor(m);
    sensor.init();
    check_true(m.log.empty(), "init_no_bus_access");
    check_true(near(sensor.readObjectTemperature(), 0x3AD2 * 0.02 - 273.15), "object_temperature");
    check_true(m.lastIs({0x07}), "object_read_command");
    m.ram[0x07] = 0x27AD;
    check_true(fabs(sensor.readObjectTemperature() + 70.01) < 0.005, "object_min");
    m.ram[0x07] = 0x7FFF;
    check_true(fabs(sensor.readObjectTemperature() - 382.19) < 0.005, "object_max");
    m.ram[0x07] = 0x8000;
    check_true(isnan(sensor.readObjectTemperature()) && sensor.lastError() == MLX90614Minimal::Error::ERROR_FLAG, "error_flag");
    m.ram[0x07] = 0x3AD2;
    m.corrupt = true;
    check_true(isnan(sensor.readObjectTemperature()) && sensor.lastError() == MLX90614Minimal::Error::PEC, "pec_mismatch");
    m.corrupt = false;
    check_true(sensor.lastError() == MLX90614Minimal::Error::PEC, "last_error_sticky_until_next_call");
    sensor.readObjectTemperature();
    check_true(sensor.lastError() == MLX90614Minimal::Error::OK, "last_error_reset");

    SMBusMock other(0x5B);
    MLX90614Minimal custom(other, 0x5B);
    check_true(!isnan(custom.readObjectTemperature()), "custom_address_pec");
    MLX90614Minimal wrong(other);
    check_true(isnan(wrong.readObjectTemperature()), "wrong_address_pec");

    SMBusMock fm;
    RecordingPin pin;
    MLX90614Full full(fm, MLX90614Minimal::I2C_ADDRESS, &pin);
    check_true(near(full.readAmbientTemperature(), 0x3AD2 * 0.02 - 273.15), "ambient");
    check_true(isnan(full.readObject2Temperature()) && full.lastError() == MLX90614Minimal::Error::SINGLE_ZONE, "object2_single_zone");
    fm.eeprom[0x05] |= 0x0040;
    check_true(near(full.readObject2Temperature(), 0x3B00 * 0.02 - 273.15), "object2_dual_zone");
    check_true(full.readRawIr(1) == 16, "raw_ir1_positive");
    check_true(full.readRawIr(2) == -32, "raw_ir2_negative");
    check_true(full.readRawIr(0) == 0 && full.lastError() == MLX90614Minimal::Error::INVALID_ARGUMENT, "raw_ir_channel");
    check_true(full.readRam(0x06) == 0x3AD2, "read_ram");
    check_true(full.readEeprom(0x05) == fm.eeprom[0x05] && fm.lastIs({0x25}), "read_eeprom_command");
    check_true(full.readRam(0x20) == 0 && full.lastError() == MLX90614Minimal::Error::INVALID_ARGUMENT, "read_ram_range");

    fm.eeWrites.clear();
    check_true(full.writeEeprom(0x02, 0xC807), "write_eeprom");
    check_true(fm.eeWrites.size() == 2 && fm.eeWrites[0] == std::make_pair((uint8_t)2, (uint16_t)0)
               && fm.eeWrites[1] == std::make_pair((uint8_t)2, (uint16_t)0xC807), "write_erase_then_write");
    check_true(fm.sent({0x22, 0x07, 0xC8, 0x48}), "write_frame");
    const uint8_t protectedCells[] = {0x0F, 0x19, 0x1C, 0x1D, 0x1E, 0x1F, 0x20};
    bool allRefused = true;
    for (uint8_t cell : protectedCells)
        allRefused = allRefused && !full.writeEeprom(cell, 0) && full.lastError() == MLX90614Minimal::Error::PROTECTED;
    check_true(allRefused, "write_refused_protected");
    SMBusMock stuck;
    stuck.stuck = true;
    MLX90614Full stuckFull(stuck);
    check_true(!stuckFull.writeEeprom(0x02, 1) && stuckFull.lastError() == MLX90614Minimal::Error::EEPROM_VERIFY, "write_verify_fails");

    check_true(full.getEmissivity() == 1.0f, "emissivity_default");
    check_true(full.setEmissivity(0.95f) && fm.eeprom[0x04] == 62258, "emissivity_word");
    check_true(!full.setEmissivity(0.05f) && !full.setEmissivity(1.01f), "emissivity_range");

    fm.eeprom[0x05] = 0x9FB4;
    const uint16_t filtered = (uint16_t)((0x9FB4 & ~0x0707) | 0x0401);
    check_true(full.setFilters(128, 1) && fm.eeprom[0x05] == filtered, "set_filters_mask");
    check_true(!full.setFilters(64, 0) && !full.setFilters(128, 8), "set_filters_range");
    check_true(full.setGain(3) && fm.eeprom[0x05] == (uint16_t)((filtered & ~0x3800) | (3 << 11)), "set_gain_mask");
    check_true(!full.setGain(8), "set_gain_range");
    check_true(full.getConfig() == fm.eeprom[0x05], "get_config");

    check_true(full.getAddress() == 0x5A, "get_address");
    check_true(full.setAddress(0x5B) && fm.eeprom[0x0E] == 0xBE5B, "set_address_keeps_msb");
    check_true(!full.setAddress(0x80) && !full.setAddress(0), "set_address_range");

    check_true(full.setRange(0.0f, 50.0f) && fm.eeprom[0x01] == 27315 && fm.eeprom[0x00] == 32315, "set_range_words");
    float lo = -1, hi = -1;
    check_true(full.getRange(lo, hi) && near(lo, 0.0) && near(hi, 50.0), "get_range");
    check_true(!full.setRange(50.0f, 0.0f), "set_range_order");

    check_true(full.readFlags() == 0x0010, "read_flags");
    check_true(full.readId() == 0x4444333322221111ULL, "read_id");

    check_true(full.sleep() && fm.lastIs({0xFF, 0xE8}), "sleep_frame");
    check_true(full.wake() && pin.levels.size() == 2 && !pin.levels[0] && pin.levels[1], "wake_pulse");
    MLX90614Full noPin(fm);
    check_true(!noPin.wake() && noPin.lastError() == MLX90614Minimal::Error::NO_WAKE_PIN, "wake_without_pin");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
