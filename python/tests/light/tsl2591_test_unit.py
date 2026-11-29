"""Unit test for the TSL2591 — runs without hardware using the I2C mock.

Verifies the ID check and initialization sequence, the command-byte
addressing, the ams lux formula, saturation handling, gain / integration
time (including the integration restart), auto-gain, power control, the
threshold windows, persistence, sleep-after-interrupt, the special-function
commands, status decoding, reset and interrupt polling by observing the mock's
registers and writes.
"""

import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.light.tsl2591 as m
from periph.chips.light.tsl2591 import (TSL2591Minimal, TSL2591Full, calculate_lux,
                                        saturation_count)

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


def near(a, b, tol=1e-6):
    return abs(a - b) <= tol * max(1.0, abs(b))


def set_counts(mock, ch0, ch1):
    mock.set_register(0xB4, ch0 & 0xFF, ch0 >> 8, ch1 & 0xFF, ch1 >> 8)


def fresh(ch0=0, ch1=0, status=0x01):
    mock = I2CConnectionMock(registers={0xB2: 0x50, 0xB3: status})
    set_counts(mock, ch0, ch1)
    return mock, TSL2591Full(mock)


def reg_writes(mock):
    return [bytes(w) for w in mock.writes if len(w) > 1]


def ref_lux(ch0, ch1, again, atime_ms):
    cpl = atime_ms * again / 408.0
    return (ch0 - ch1) * (1.0 - ch1 / ch0) / cpl


# --- init: ID check, CONFIG <- 0x10, ENABLE <- 0x03, waits for AVALID
mock, chip = fresh()
check_true('init_reads_id', bytes([0xB2]) in [bytes(w) for w in mock.writes])
check_true('init_sequence', reg_writes(mock) == [bytes([0xA1, 0x10]), bytes([0xA0, 0x03])])
check_true('init_polls_status', bytes([0xB3]) in [bytes(w) for w in mock.writes])
check_true('init_defaults', chip.get_gain() == m.GAIN_MEDIUM and chip.get_integration_time() == m.ATIME_100MS)

check_raises('init_raises_on_bad_id', OSError,
             lambda: TSL2591Minimal(I2CConnectionMock(registers={0xB2: 0x00, 0xB3: 0x01})))
check_raises('init_raises_on_avalid_timeout', OSError,
             lambda: TSL2591Minimal(I2CConnectionMock(registers={0xB2: 0x50, 0xB3: 0x00})))

# --- read: block read at 0xB4 and the lux formula
mock, chip = fresh(1000, 200)
lux = chip.read()
check_true('read_lux_formula', near(lux, ref_lux(1000, 200, 25.0, 100)))
check_true('read_lux_value', abs(lux - 104.448) < 0.001)
check_true('read_block_command', bytes([0xB4]) in [bytes(w) for w in mock.writes])
check_true('read_lux_alias', near(chip.read_lux(), lux))
check_true('read_raw', chip.read_raw() == (1000, 200))

mock, chip = fresh(0, 0)
check_true('read_zero_ch0', chip.read() == 0.0)

mock, chip = fresh(36863, 100)
check_raises('read_saturated_100ms', ValueError, chip.read)
mock, chip = fresh(1000, 36863)
check_raises('read_saturated_ch1', ValueError, chip.read)
mock, chip = fresh(40000, 100)
chip.set_integration_time(m.ATIME_200MS)
check_true('read_not_saturated_200ms', chip.read() > 0)
mock, chip = fresh(65535, 100)
chip.set_integration_time(m.ATIME_600MS)
check_raises('read_saturated_600ms', ValueError, chip.read)

check_true('saturation_count', saturation_count(0) == 36863 and saturation_count(1) == 65535
           and saturation_count(5) == 65535)

# --- calculate_lux for every gain and integration time
ok = True
for gain, factor in ((m.GAIN_LOW, 1.0), (m.GAIN_MEDIUM, 25.0), (m.GAIN_HIGH, 428.0), (m.GAIN_MAX, 9876.0)):
    for atime in range(6):
        if not near(calculate_lux(5000, 1200, gain, atime), ref_lux(5000, 1200, factor, (atime + 1) * 100)):
            ok = False
check_true('calculate_lux_all_settings', ok)
check_true('lux_from_raw', near(chip.lux_from_raw(1000, 200, m.GAIN_MEDIUM, 0), 104.448))
check_raises('calculate_lux_bad_gain', ValueError, lambda: calculate_lux(1, 0, 0x40, 0))
check_raises('calculate_lux_bad_atime', ValueError, lambda: calculate_lux(1, 0, 0, 6))

# --- gain / integration time: CONFIG write plus AEN restart
mock, chip = fresh()
mock.writes.clear()
chip.set_gain(m.GAIN_HIGH)
check_true('set_gain_writes', reg_writes(mock) == [bytes([0xA1, 0x20]), bytes([0xA0, 0x01]), bytes([0xA0, 0x03])])
check_true('get_gain', chip.get_gain() == m.GAIN_HIGH)
check_raises('set_gain_invalid', ValueError, lambda: chip.set_gain(0x15))
mock.writes.clear()
chip.set_integration_time(m.ATIME_300MS)
check_true('set_integration_time_writes', reg_writes(mock)[0] == bytes([0xA1, 0x22]))
check_true('get_integration_time', chip.get_integration_time() == 2)
check_true('integration_time_s', near(chip.integration_time(), 0.3))
check_raises('set_integration_time_invalid', ValueError, lambda: chip.set_integration_time(6))
chip.disable()
mock.writes.clear()
chip.set_gain(m.GAIN_LOW)
check_true('set_gain_disabled_no_restart', reg_writes(mock) == [bytes([0xA1, 0x02])])


# --- auto_gain against a mock whose counts follow the configured gain
class LightMock(I2CConnectionMock):
    def __init__(self, base):
        I2CConnectionMock.__init__(self, registers={0xB2: 0x50, 0xB3: 0x01})
        self.base = base

    def write_read(self, data, n):
        if data[0] == 0xB4:
            factor = {0x00: 1, 0x10: 25, 0x20: 428, 0x30: 9876}[self.registers.get(0xA1, 0) & 0x30]
            ch0 = min(int(self.base * factor), 0xFFFF)
            ch1 = min(int(self.base * factor * 0.2), 0xFFFF)
            set_counts(self, ch0, ch1)
        return I2CConnectionMock.write_read(self, data, n)


chip = TSL2591Full(LightMock(0.5))
check_true('auto_gain_dim', chip.auto_gain() == m.GAIN_HIGH)
chip = TSL2591Full(LightMock(2000.0))
check_true('auto_gain_bright', chip.auto_gain() == m.GAIN_LOW)
chip = TSL2591Full(LightMock(100.0))
check_true('auto_gain_stays', chip.auto_gain() == m.GAIN_MEDIUM)
chip = TSL2591Full(LightMock(0.001))
check_true('auto_gain_darkness', chip.auto_gain() == m.GAIN_MAX)
chip = TSL2591Full(LightMock(1e6))
check_true('auto_gain_saturated_low', chip.auto_gain() == m.GAIN_LOW)
chip = TSL2591Full(LightMock(10.0))
check_true('auto_gain_custom_limits', chip.auto_gain(min_count=10, max_count=100) == m.GAIN_LOW)

# --- power, data_valid, status, device_id
mock, chip = fresh()
mock.writes.clear()
chip.disable()
chip.enable()
check_true('disable_enable', reg_writes(mock) == [bytes([0xA0, 0x00]), bytes([0xA0, 0x03])])
check_true('data_valid', chip.data_valid())
mock.registers[0xB3] = 0x00
check_true('data_invalid', not chip.data_valid())
mock.registers[0xB3] = 0x31
check_true('status_decoded', chip.status() == {'avalid': True, 'aint': True, 'npintr': True})
mock.registers[0xB3] = 0x10
check_true('status_aint_only', chip.status() == {'avalid': False, 'aint': True, 'npintr': False})
check_true('device_id', chip.device_id() == 0x50)

# --- thresholds, persistence, SAI
mock, chip = fresh()
mock.writes.clear()
chip.set_thresholds(0x1234, 0xABCD)
check_true('thresholds_persist', reg_writes(mock)[-1] == bytes([0xA4, 0x34, 0x12, 0xCD, 0xAB]))
chip.set_thresholds(100, 200, no_persist=True)
check_true('thresholds_no_persist', reg_writes(mock)[-1] == bytes([0xA8, 100, 0, 200, 0]))
check_raises('thresholds_invalid', ValueError, lambda: chip.set_thresholds(-1, 10))
check_raises('thresholds_too_high', ValueError, lambda: chip.set_thresholds(0, 0x10000))
chip.set_persistence(3)
check_true('persistence_3', reg_writes(mock)[-1] == bytes([0xAC, 0x03]))
chip.set_persistence(60)
check_true('persistence_60', reg_writes(mock)[-1] == bytes([0xAC, 0x0F]))
chip.set_persistence(4)
check_true('persistence_nearest_tie_down', reg_writes(mock)[-1] == bytes([0xAC, 0x03]))
chip.set_persistence(12)
check_true('persistence_nearest', reg_writes(mock)[-1] == bytes([0xAC, 0x05]))
check_raises('persistence_invalid', ValueError, lambda: chip.set_persistence(61))
chip.set_sleep_after_interrupt(True)
check_true('sai_on', reg_writes(mock)[-1] == bytes([0xA0, 0x43]))
chip.set_sleep_after_interrupt(False)
check_true('sai_off', reg_writes(mock)[-1] == bytes([0xA0, 0x03]))

# --- interrupt enables and special functions
chip.enable_interrupt(m.SOURCE_ALS)
check_true('enable_interrupt_als', reg_writes(mock)[-1] == bytes([0xA0, 0x13]))
chip.enable_interrupt(m.SOURCE_NO_PERSIST)
check_true('enable_interrupt_np', reg_writes(mock)[-1] == bytes([0xA0, 0x93]))
chip.disable()
check_true('disable_keeps_int_enables', reg_writes(mock)[-1] == bytes([0xA0, 0x90]))
chip.enable()
chip.disable_interrupt(m.SOURCE_ALS | m.SOURCE_NO_PERSIST)
check_true('disable_interrupt_both', reg_writes(mock)[-1] == bytes([0xA0, 0x03]))
mock.writes.clear()
chip.force_interrupt()
chip.clear_interrupt()
chip.clear_interrupt(no_persist=True)
chip.clear_interrupt(both=True)
check_true('special_functions', [bytes(w) for w in mock.writes] ==
           [bytes([0xE4]), bytes([0xE6]), bytes([0xEA]), bytes([0xE7])])

# --- poll_interrupt clears what it reports
for status, expected, clear in ((0x01, 0, None), (0x11, 0x10, 0xE6), (0x21, 0x20, 0xEA), (0x31, 0x30, 0xE7)):
    mock.registers[0xB3] = status
    mock.writes.clear()
    result = chip.poll_interrupt()
    single = [bytes(w) for w in mock.writes if len(w) == 1 and w[0] >= 0xE0]
    check_true('poll_interrupt_0x%02X' % status,
               result == expected and single == ([] if clear is None else [bytes([clear])]))


# --- on_interrupt with a pin: handler polls, clears and calls back
class FakePin:
    def __init__(self):
        self.handler = None

    def on_edge(self, handler, edge):
        self.handler = handler

    def off_edge(self, handler):
        self.handler = None


pin = FakePin()
got = []
chip.on_interrupt(lambda s: got.append(s), int_pin=pin)
mock.registers[0xB3] = 0x11
pin.handler()
check_true('on_interrupt_callback', got == [0x10])
mock.registers[0xB3] = 0x01
pin.handler()
check_true('on_interrupt_no_spurious', got == [0x10])
chip.off_interrupt()
check_true('off_interrupt', pin.handler is None)

# --- reset: SRESET, then the Minimal defaults again (NACK tolerated)
mock, chip = fresh()
chip.set_gain(m.GAIN_MAX)
chip.enable_interrupt(m.SOURCE_ALS)
mock.writes.clear()
mock.fail_next_writes(1)
chip.reset()
check_true('reset_sequence', reg_writes(mock) == [bytes([0xA1, 0x80]), bytes([0xA1, 0x10]), bytes([0xA0, 0x03])])
check_true('reset_defaults', chip.get_gain() == m.GAIN_MEDIUM and chip.get_integration_time() == 0)

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
