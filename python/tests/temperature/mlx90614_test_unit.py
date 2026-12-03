"""Unit test for the MLX90614 — runs without hardware using the I2C mock.

Simulates the SMBus word protocol with PEC: verifies the datasheet PEC
examples (read 0x07 → 0x3AD2 PEC 0x30, sleep PEC 0xE8, write EEPROM 0x02
PEC 0x48), temperature conversion and the error flag, PEC mismatch
detection, sign-magnitude raw IR decoding, the EEPROM erase/write/verify
sequence and its protected cells, emissivity, filter/gain bit masks,
address, range, flags, ID, sleep and wake.
"""

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.temperature import mlx90614
from periph.chips.temperature.mlx90614 import MLX90614Minimal, MLX90614Full, _crc8

mlx90614._EEPROM_WAIT_S = 0
mlx90614._WAKE_LOW_S = 0
mlx90614._WAKE_VALID_S = 0

passed = 0
failed = 0


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


def check_raises(label, fn, exc=ValueError):
    global passed, failed
    try:
        fn()
    except exc:
        print('PASS', label)
        passed += 1
        return
    print('FAIL', label)
    failed += 1


class SMBusMock(I2CConnectionMock):
    """MLX90614 model: RAM/EEPROM words, flags, PEC on every transfer."""

    def __init__(self, sa=0x5A):
        super().__init__()
        self.sa = sa
        self.ram = {0x04: 0x0010, 0x05: 0x8020, 0x06: 0x3AD2, 0x07: 0x3AD2, 0x08: 0x3B00}
        self.eeprom = {0x00: 0x9993, 0x01: 0x62E3, 0x04: 0xFFFF, 0x05: 0x9FB4, 0x0E: 0xBE5A,
                       0x1C: 0x1111, 0x1D: 0x2222, 0x1E: 0x3333, 0x1F: 0x4444}
        self.flags = 0x0010
        self.corrupt = False
        self.ee_writes = []

    def word(self, cmd):
        if cmd == 0xF0:
            return self.flags
        if cmd < 0x20:
            return self.ram.get(cmd, 0)
        return self.eeprom.get(cmd - 0x20, 0)

    def write_read(self, data, n):
        self.writes.append(bytes(data))
        cmd = data[0]
        w = self.word(cmd)
        lsb, msb = w & 0xFF, w >> 8
        pec = _crc8(bytes([self.sa << 1, cmd, (self.sa << 1) | 1, lsb, msb]))
        if self.corrupt:
            pec ^= 1
        return bytes([lsb, msb, pec])[:n]

    def write(self, data):
        data = bytes(data)
        self.writes.append(data)
        if len(data) == 4 and 0x20 <= data[0] < 0x40:
            assert data[3] == _crc8(bytes([self.sa << 1]) + data[:3])
            value = data[1] | (data[2] << 8)
            self.eeprom[data[0] - 0x20] = value
            self.ee_writes.append((data[0] - 0x20, value))


class Pin:
    def __init__(self):
        self.levels = []

    def set(self, high):
        self.levels.append(bool(high))


check_true('pec_read_example', _crc8([0xB4, 0x07, 0xB5, 0xD2, 0x3A]) == 0x30)
check_true('pec_write_example', _crc8([0xB4, 0x22, 0x07, 0xC8]) == 0x48)
check_true('pec_sleep_example', _crc8([0xB4, 0xFF]) == 0xE8)

mock = SMBusMock()
sensor = MLX90614Minimal(mock)
check_true('init_no_bus_access', mock.writes == [])
t = sensor.read_object_temperature()
check_true('object_temperature', abs(t - (0x3AD2 * 0.02 - 273.15)) < 1e-9)
check_true('object_read_command', mock.writes[-1] == b'\x07')
mock.ram[0x07] = 0x27AD
check_true('object_min', abs(sensor.read_object_temperature() - (-70.01)) < 0.005)
mock.ram[0x07] = 0x7FFF
check_true('object_max', abs(sensor.read_object_temperature() - 382.19) < 0.005)
mock.ram[0x07] = 0x8000
check_raises('error_flag', sensor.read_object_temperature, OSError)
mock.ram[0x07] = 0x3AD2
mock.corrupt = True
check_raises('pec_mismatch', sensor.read_object_temperature, OSError)
mock.corrupt = False

other = SMBusMock(0x5B)
check_true('custom_address_pec', abs(MLX90614Minimal(other, 0x5B).read_object_temperature() - t) < 1e-9)
check_raises('wrong_address_pec', MLX90614Minimal(other).read_object_temperature, OSError)

mock = SMBusMock()
pin = Pin()
full = MLX90614Full(mock, wake_pin=pin)
check_true('ambient', abs(full.read_ambient_temperature() - (0x3AD2 * 0.02 - 273.15)) < 1e-9)
check_raises('object2_single_zone', full.read_object2_temperature, OSError)
mock.eeprom[0x05] |= 0x0040
check_true('object2_dual_zone', abs(full.read_object2_temperature() - (0x3B00 * 0.02 - 273.15)) < 1e-9)
check_true('raw_ir1_positive', full.read_raw_ir(1) == 16)
check_true('raw_ir2_negative', full.read_raw_ir(2) == -32)
check_raises('raw_ir_channel', lambda: full.read_raw_ir(0))
check_true('read_ram', full.read_ram(0x06) == 0x3AD2)
check_true('read_eeprom_command', full.read_eeprom(0x05) == mock.eeprom[0x05] and mock.writes[-1] == b'\x25')
check_raises('read_ram_range', lambda: full.read_ram(0x20))
check_raises('read_eeprom_range', lambda: full.read_eeprom(-1))

mock.ee_writes = []
full.write_eeprom(0x02, 0xC807)
check_true('write_erase_then_write', mock.ee_writes == [(0x02, 0x0000), (0x02, 0xC807)])
check_true('write_frame', b'\x22\x07\xC8\x48' in mock.writes)
for cell in (0x0F, 0x19, 0x1C, 0x1D, 0x1E, 0x1F, 0x20):
    check_raises('write_refused_0x%02X' % cell, lambda: full.write_eeprom(cell, 0))
check_raises('write_value_range', lambda: full.write_eeprom(0x02, 0x10000))


class StuckMock(SMBusMock):
    def write(self, data):
        self.writes.append(bytes(data))


check_raises('write_verify_fails', lambda: MLX90614Full(StuckMock()).write_eeprom(0x02, 1), OSError)

check_true('emissivity_default', full.get_emissivity() == 1.0)
full.set_emissivity(0.95)
check_true('emissivity_word', mock.eeprom[0x04] == round(65535 * 0.95))
check_raises('emissivity_low', lambda: full.set_emissivity(0.05))
check_raises('emissivity_high', lambda: full.set_emissivity(1.01))

mock.eeprom[0x05] = 0x9FB4
full.set_filters(128, 1)
check_true('set_filters_mask', mock.eeprom[0x05] == (0x9FB4 & ~0x0707) | 0x0401)
check_raises('set_filters_fir', lambda: full.set_filters(64, 0))
check_raises('set_filters_iir', lambda: full.set_filters(128, 8))
full.set_gain(3)
check_true('set_gain_mask', mock.eeprom[0x05] == (((0x9FB4 & ~0x0707) | 0x0401) & ~0x3800) | (3 << 11))
check_raises('set_gain_range', lambda: full.set_gain(8))
check_true('get_config', full.get_config() == mock.eeprom[0x05])

check_true('get_address', full.get_address() == 0x5A)
full.set_address(0x5B)
check_true('set_address_keeps_msb', mock.eeprom[0x0E] == 0xBE5B)
check_raises('set_address_range', lambda: full.set_address(0x80))
check_raises('set_address_zero', lambda: full.set_address(0))

full.set_range(0.0, 50.0)
check_true('set_range_words', mock.eeprom[0x01] == 27315 and mock.eeprom[0x00] == 32315)
lo, hi = full.get_range()
check_true('get_range', abs(lo) < 1e-9 and abs(hi - 50.0) < 1e-9)
check_raises('set_range_order', lambda: full.set_range(50.0, 0.0))

check_true('read_flags', full.read_flags() == 0x0010)
check_true('read_id', full.read_id() == 0x4444333322221111)

full.sleep()
check_true('sleep_frame', mock.writes[-1] == b'\xFF\xE8')
full.wake()
check_true('wake_pulse', pin.levels == [False, True])
check_raises('wake_without_pin', MLX90614Full(mock).wake, OSError)

print('===DONE: %d passed, %d failed===' % (passed, failed))
