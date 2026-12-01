"""Unit test for the VEML6075 — runs without hardware using the I2C mock.

The VEML6075 addresses 16-bit registers by command code (low byte first), so
the test subclasses ``I2CConnectionMock`` with a word store per command. It
verifies the ID check and the init word, the UV-index and irradiance
conversions (including the integration-time scaling), every UV_CONF field
(with non-zero neighbours to catch mask bugs), the reserved-bit masking,
range checks and active-force triggering.
"""

import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.light.veml6075 as m
from periph.chips.light.veml6075 import VEML6075Minimal, VEML6075Full

m._WAIT_FACTOR = 0.0  # skip the waits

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


def check_raises(label, exc, fn):
    try:
        fn()
        check_true(label, False)
    except exc:
        check_true(label, True)


def close(a, b, eps=1e-6):
    return abs(a - b) <= eps


class WordMock(I2CConnectionMock):
    """I2C mock with one 16-bit word per command code."""

    def __init__(self, words=None):
        super().__init__()
        self.words = {0x0C: 0x0026}
        self.words.update(words or {})

    def read_reg(self, reg, length):
        self.writes.append(bytes([reg]))
        word = self.words.get(reg, 0)
        return bytes([word & 0xFF, (word >> 8) & 0xFF])[:length]

    def write_reg(self, reg, data):
        data = bytes(data)
        self.writes.append(bytes([reg]) + data)
        self.words[reg] = data[0] | (data[1] << 8)


def fresh(words=None, cls=VEML6075Full):
    mock = WordMock(words)
    return mock, cls(mock)


# --- init

mock, chip = fresh(cls=VEML6075Minimal)
check_true('init_writes_conf', mock.words[0x00] == 0x0010)
check_true('init_write_bytes', bytes([0x00, 0x10, 0x00]) in mock.writes)
check_raises('init_id_mismatch', OSError, lambda: VEML6075Minimal(WordMock({0x0C: 0x0086})))
mock, chip = fresh({0x0C: 0x1026}, cls=VEML6075Minimal)
check_true('init_id_masked', mock.words[0x00] == 0x0010)

# --- read and UV index

DATA = {0x07: 1000, 0x09: 800, 0x0A: 100, 0x0B: 50}
mock, chip = fresh(DATA)
uva_comp = 1000 - 2.22 * 100 - 1.33 * 50
uvb_comp = 800 - 2.95 * 100 - 1.74 * 50
expected = (uva_comp * 0.001461 + uvb_comp * 0.002591) / 2
result = chip.read()
check_true('read_uva', result['uva'] == 1000)
check_true('read_uvb', result['uvb'] == 800)
check_true('read_uv_index', close(result['uv_index'], expected))
check_true('read_uv_index_method', close(chip.read_uv_index(), expected))
check_true('read_uva_method', chip.read_uva() == 1000)
check_true('read_uvb_method', chip.read_uvb() == 800)
check_true('read_comp', chip.read_comp() == (100, 50))
check_true('read_all', chip.read_all() == (1000, 800, 100, 50))
mock.words[0x07] = 0x1234
check_true('read_low_byte_first', chip.read_uva() == 0x1234)
mock.words[0x07] = 1000

chip.set_integration_time(200)
check_true('uv_index_scaled_by_it', close(chip.read_uv_index(), expected / 2))
chip.set_integration_time(100)
chip.set_compensation_coefficients(1.0, 2.0, 3.0, 4.0, 0.01, 0.02)
custom = ((1000 - 100 - 100) * 0.01 + (800 - 300 - 200) * 0.02) / 2
check_true('custom_coefficients', close(chip.read_uv_index(), custom))

# --- irradiance: counts / (responsivity × IT / 50) × 0.01 W/m²

mock, chip = fresh({0x07: 930, 0x09: 2100})
check_true('uva_irradiance_100ms', close(chip.read_uva_irradiance(), 930 / (0.93 * 2) * 0.01))
check_true('uvb_irradiance_100ms', close(chip.read_uvb_irradiance(), 2100 / (2.1 * 2) * 0.01))
chip.set_integration_time(50)
check_true('uva_irradiance_50ms', close(chip.read_uva_irradiance(), 10.0))

# --- UV_CONF fields

mock, chip = fresh()
mock.words[0x00] = 0x0B  # HD, AF, SD set
chip.set_integration_time(800)
check_true('it_800_keeps_neighbours', mock.words[0x00] == 0x4B)
check_true('get_it_800', chip.get_integration_time() == 800)
chip.set_integration_time(50)
check_true('it_50', mock.words[0x00] == 0x0B)
check_raises('it_invalid', ValueError, lambda: chip.set_integration_time(150))
mock.words[0x00] = 0x50
check_raises('get_it_reserved', OSError, chip.get_integration_time)

mock.words[0x00] = 0x33  # IT 200 ms, AF, SD
chip.set_high_dynamic(True)
check_true('hd_on', mock.words[0x00] == 0x3B)
chip.set_high_dynamic(False)
check_true('hd_off', mock.words[0x00] == 0x33)
chip.power_on()
check_true('power_on', mock.words[0x00] == 0x32)
chip.shutdown()
check_true('shutdown', mock.words[0x00] == 0x33)
chip.set_active_force(False)
check_true('af_off', mock.words[0x00] == 0x31)
chip.set_active_force(True)
check_true('af_on', mock.words[0x00] == 0x33)

mock.words[0x00] = 0xFF84  # reserved bits and a stale trigger bit
chip.set_high_dynamic(True)
check_true('reserved_and_trig_cleared', mock.words[0x00] == 0x08)

# --- active force trigger

mock, chip = fresh(DATA)
chip.set_active_force(True)
mock.writes.clear()
check_true('trigger_returns', chip.trigger() == (1000, 800, 100, 50))
check_true('trigger_write', bytes([0x00, 0x16, 0x00]) in mock.writes)

# --- device ID

mock, chip = fresh({0x0C: 0x1026})
check_true('device_id', chip.device_id() == 0x1026)

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
