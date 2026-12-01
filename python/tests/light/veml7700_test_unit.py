"""Unit test for the VEML7700 — runs without hardware using the I2C mock.

The VEML7700 addresses 16-bit registers by command code (low byte first), so
the test subclasses ``I2CConnectionMock`` with a word store per command. It
verifies the ID check and the init words, the lux conversion and resolution
table, every ALS_CONF_0 field (with non-zero neighbours to catch mask bugs),
the threshold window, power saving, range checks and auto-ranging.
"""

import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.light.veml7700 as m
from periph.chips.light.veml7700 import VEML7700Minimal, VEML7700Full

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
        self.words = {0x00: 0x0001, 0x07: 0xC481}
        self.words.update(words or {})

    def read_reg(self, reg, length):
        self.writes.append(bytes([reg]))
        word = self.words.get(reg, 0)
        return bytes([word & 0xFF, (word >> 8) & 0xFF])[:length]

    def write_reg(self, reg, data):
        data = bytes(data)
        self.writes.append(bytes([reg]) + data)
        self.words[reg] = data[0] | (data[1] << 8)


def fresh(words=None, cls=VEML7700Full):
    mock = WordMock(words)
    return mock, cls(mock)


# --- init

mock, chip = fresh({0x03: 0x0007}, cls=VEML7700Minimal)
check_true('init_conf_powered_on', mock.words[0x00] == 0x0000)
check_true('init_power_saving_off', mock.words[0x03] == 0x0000)
check_true('init_write_bytes', bytes([0x00, 0x00, 0x00]) in mock.writes)
check_raises('init_id_mismatch', OSError, lambda: VEML7700Minimal(WordMock({0x07: 0x0026})))
mock, chip = fresh({0x07: 0xD481}, cls=VEML7700Minimal)
check_true('init_id_option_0x90', mock.words[0x00] == 0x0000)

# --- read_lux

mock, chip = fresh({0x04: 1000}, cls=VEML7700Minimal)
check_true('read_lux_default', close(chip.read_lux(), 67.2))
check_true('read_lux_le', close(fresh({0x04: 0x1234}, cls=VEML7700Minimal)[1].read_lux(),
                                0x1234 * 0.0672))

# --- resolution table

check_true('res_x2_800', close(m.resolution_for(2, 800), 0.0042))
check_true('res_x2_100', close(m.resolution_for(2, 100), 0.0336))
check_true('res_x1_100', close(m.resolution_for(1, 100), 0.0672))
check_true('res_x1_8_25', close(m.resolution_for(0.125, 25), 2.1504))

# --- raw channels

mock, chip = fresh({0x04: 0xABCD, 0x05: 0x1357})
check_true('read_raw', chip.read_raw() == 0xABCD)
check_true('read_white', chip.read_white() == 0x1357)
check_true('read_id', chip.read_id() == 0xC481)

# --- gain and integration time

mock, chip = fresh({0x04: 1000})
chip.set_persistence(8)
chip.enable_threshold_flags(True)
for gain, code in ((2, 0b01), (0.125, 0b10), (0.25, 0b11), (1, 0b00)):
    chip.set_gain(gain)
    check_true('gain_%s' % gain, mock.words[0x00] == (code << 11) | 0x0032
               and chip.get_gain() == gain)
for ms, code in ((25, 0b1100), (50, 0b1000), (200, 0b0001), (400, 0b0010),
                 (800, 0b0011), (100, 0b0000)):
    chip.set_integration_time(ms)
    check_true('it_%d' % ms, mock.words[0x00] == (code << 6) | 0x0032
               and chip.get_integration_time() == ms)
chip.set_gain(2)
chip.set_integration_time(800)
check_true('gain_it_combined', mock.words[0x00] == 0x08F2)
check_true('resolution_tracks', close(chip.resolution(), 0.0042))
check_true('read_lux_tracks', close(chip.read_lux(), 4.2))
check_raises('gain_invalid', ValueError, lambda: chip.set_gain(4))
check_raises('it_invalid', ValueError, lambda: chip.set_integration_time(150))
check_true('invalid_kept', mock.words[0x00] == 0x08F2)

# --- persistence, flags, power

mock, chip = fresh()
chip.set_gain(0.25)
for count, code in ((2, 1), (4, 2), (8, 3), (1, 0)):
    chip.set_persistence(count)
    check_true('pers_%d' % count, mock.words[0x00] == 0x1800 | (code << 4))
check_raises('pers_invalid', ValueError, lambda: chip.set_persistence(3))
chip.enable_threshold_flags(True)
check_true('int_en_on', mock.words[0x00] == 0x1802)
chip.shutdown()
check_true('shutdown', mock.words[0x00] == 0x1803)
chip.wake()
check_true('wake', mock.words[0x00] == 0x1802)
chip.enable_threshold_flags(False)
check_true('int_en_off', mock.words[0x00] == 0x1800)

for mode in (1, 2, 3, 4):
    chip.set_power_saving(mode)
    check_true('psm_%d' % mode, mock.words[0x03] == ((mode - 1) << 1) | 1)
chip.set_power_saving(3, False)
check_true('psm_disabled', mock.words[0x03] == 0x0004)
check_raises('psm_invalid_0', ValueError, lambda: chip.set_power_saving(0))
check_raises('psm_invalid_5', ValueError, lambda: chip.set_power_saving(5))

# --- thresholds and flags

chip.set_thresholds(0x0102, 0xFEDC)
check_true('thresholds_regs', mock.words[0x02] == 0x0102 and mock.words[0x01] == 0xFEDC)
check_true('thresholds_bytes', bytes([0x01, 0xDC, 0xFE]) in mock.writes)
check_true('get_thresholds', chip.get_thresholds() == (0x0102, 0xFEDC))
check_raises('thresholds_invalid', ValueError, lambda: chip.set_thresholds(-1, 10))
check_raises('thresholds_invalid_high', ValueError, lambda: chip.set_thresholds(0, 0x10000))
mock.words[0x06] = 0xFFFF
check_true('flags_masked', chip.read_interrupt_flags() == 0xC000)
mock.words[0x06] = m.FLAG_HIGH
check_true('flag_high', chip.read_interrupt_flags() == 0x4000)


# --- auto range

class LightMock(WordMock):
    """Returns an ALS count proportional to gain × integration time."""

    def __init__(self, lux):
        super().__init__()
        self.lux = lux

    def read_reg(self, reg, length):
        if reg == 0x04:
            conf = self.words[0x00]
            gain = {0: 1.0, 1: 2.0, 2: 0.125, 3: 0.25}[(conf >> 11) & 3]
            it = {12: 25, 8: 50, 0: 100, 1: 200, 2: 400, 3: 800}[(conf >> 6) & 15]
            self.words[0x04] = min(65535, int(self.lux / m.resolution_for(gain, it)))
        return super().read_reg(reg, length)


chip = VEML7700Full(LightMock(1000.0))
check_true('auto_in_window_kept', close(chip.auto_range(), 1000.0, 0.1)
           and chip.get_gain() == 1.0 and chip.get_integration_time() == 100)
chip = VEML7700Full(LightMock(10.0))
lux = chip.auto_range()
check_true('auto_dark_steps_up', chip.get_gain() == 2.0 and chip.get_integration_time() == 400
           and close(lux, 10.0, 0.01))
chip = VEML7700Full(LightMock(30000.0))
lux = chip.auto_range()
check_true('auto_bright_steps_down', chip.get_gain() == 0.25 and chip.get_integration_time() == 25
           and close(lux, 30000.0, 2.0))
chip = VEML7700Full(LightMock(0.0))
chip.auto_range()
check_true('auto_dark_limit', chip.get_gain() == 2.0 and chip.get_integration_time() == 800)
chip = VEML7700Full(LightMock(500000.0))
chip.auto_range()
check_true('auto_bright_limit', chip.get_gain() == 0.125 and chip.get_integration_time() == 25)

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
