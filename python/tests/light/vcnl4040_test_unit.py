"""Unit test for the VCNL4040 — runs without hardware using the I2C mock.

The VCNL4040 addresses 16-bit registers by command code (low byte first), so
the test subclasses ``I2CConnectionMock`` with a word store per command and
an INT_FLAG register that clears on read. It verifies the ID check and the
init words, data conversion, every read-modify-write field (with non-zero
neighbours to catch mask bugs), range checks, the PS threshold limit at
12 bit, active-force triggering, the logic-output guard and interrupt
enable / poll / callback delivery.
"""

import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.light.vcnl4040 as m
from periph.chips.light.vcnl4040 import VCNL4040Minimal, VCNL4040Full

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


class WordMock(I2CConnectionMock):
    """I2C mock with one 16-bit word per command code; 0x0B clears on read."""

    def __init__(self, words=None):
        super().__init__()
        self.words = {0x0C: 0x0186}
        self.words.update(words or {})

    def read_reg(self, reg, length):
        self.writes.append(bytes([reg]))
        word = self.words.get(reg, 0)
        if reg == 0x0B:
            self.words[reg] = 0
        return bytes([word & 0xFF, (word >> 8) & 0xFF])[:length]

    def write_reg(self, reg, data):
        data = bytes(data)
        self.writes.append(bytes([reg]) + data)
        self.words[reg] = data[0] | (data[1] << 8)

    def word_writes(self):
        return [(w[0], w[1] | (w[2] << 8)) for w in self.writes if len(w) == 3]


def fresh(words=None):
    mock = WordMock(words)
    return mock, VCNL4040Full(mock)


# --- init: ID check and the three configuration words
mock, chip = fresh()
check_true('init_reads_id', mock.writes[0] == bytes([0x0C]))
check_true('init_words', mock.word_writes() == [(0x00, 0x0000), (0x03, 0x0880), (0x04, 0x8000)])
check_raises('init_raises_on_bad_id', OSError, lambda: VCNL4040Minimal(WordMock({0x0C: 0x0000})))
check_true('init_low_byte_first', mock.writes[2] == bytes([0x03, 0x80, 0x08]))

# --- data
mock, chip = fresh({0x08: 0x1234, 0x09: 1000, 0x0A: 777})
check_true('read_proximity', chip.read_proximity() == 0x1234)
check_true('read_lux_default', abs(chip.read_lux() - 100.0) < 1e-9)
check_true('read_als', chip.read_als() == 1000)
check_true('read_white', chip.read_white() == 777)
minimal = VCNL4040Minimal(WordMock({0x09: 65535}))
check_true('minimal_read_lux_max', abs(minimal.read_lux() - 6553.5) < 1e-9)
check_true('als_sensitivity', m.als_sensitivity(640) == 0.0125)
check_true('als_max_range', abs(m.als_max_range(640) - 819.1875) < 1e-9)
check_raises('als_sensitivity_invalid', ValueError, lambda: m.als_sensitivity(100))

# --- ALS_CONF fields (neighbour bits preserved)
mock, chip = fresh()
mock.words[0x00] = 0x000E  # PERS=11, INT_EN=1, SD=0
chip.set_als_integration_time(320)
check_true('als_it_field', mock.words[0x00] == 0x008E)
check_true('als_it_read_back', chip.get_als_integration_time() == 320)
check_true('read_lux_follows_it', abs(chip.read_lux() - 0.0) < 1e-9)
mock.words[0x09] = 4000
check_true('read_lux_320ms', abs(chip.read_lux() - 100.0) < 1e-9)
chip.set_als_persistence(2)
check_true('als_pers_field', mock.words[0x00] == 0x0086)
chip.als_disable()
check_true('als_disable', mock.words[0x00] == 0x0087)
chip.als_enable()
check_true('als_enable', mock.words[0x00] == 0x0086)
check_raises('als_it_invalid', ValueError, lambda: chip.set_als_integration_time(100))
check_raises('als_pers_invalid', ValueError, lambda: chip.set_als_persistence(3))
mock.words[0x00] = 0x00C0
check_true('get_als_it_640', chip.get_als_integration_time() == 640)

chip.set_als_thresholds(100, 50000)
check_true('als_thresholds_regs', mock.words[0x02] == 100 and mock.words[0x01] == 50000)
check_true('get_als_thresholds', chip.get_als_thresholds() == (100, 50000))
check_raises('als_thresholds_range', ValueError, lambda: chip.set_als_thresholds(0, 65536))

# --- PS_CONF1/2 fields
mock, chip = fresh()
mock.words[0x03] = 0x0B3E  # HD=1, INT=11, PERS=11, IT=111, SD=0
chip.set_ps_duty(40)
check_true('ps_duty_field', mock.words[0x03] == 0x0B3E)
chip.set_ps_duty(320)
check_true('ps_duty_320', mock.words[0x03] == 0x0BFE)
chip.set_ps_integration_time(1.5)
check_true('ps_it_field', mock.words[0x03] == 0x0BF2)
chip.set_ps_integration_time(8)
check_true('ps_it_8t', mock.words[0x03] == 0x0BFE)
chip.set_ps_persistence(2)
check_true('ps_pers_field', mock.words[0x03] == 0x0BDE)
chip.set_ps_resolution(12)
check_true('ps_resolution_12', mock.words[0x03] == 0x03DE)
chip.set_ps_resolution(16)
check_true('ps_resolution_16', mock.words[0x03] == 0x0BDE)
chip.ps_disable()
check_true('ps_disable', mock.words[0x03] == 0x0BDF)
chip.ps_enable()
check_true('ps_enable', mock.words[0x03] == 0x0BDE)
check_raises('ps_duty_invalid', ValueError, lambda: chip.set_ps_duty(100))
check_raises('ps_it_invalid', ValueError, lambda: chip.set_ps_integration_time(5))
check_raises('ps_pers_invalid', ValueError, lambda: chip.set_ps_persistence(5))
check_raises('ps_resolution_invalid', ValueError, lambda: chip.set_ps_resolution(14))

# --- PS_CONF3 / PS_MS fields
mock, chip = fresh()
mock.words[0x04] = 0x8719  # WHITE_EN=1 (off), LED_I=111, SMART=1, AF=1, SC=1
chip.set_ps_multi_pulse(8)
check_true('ps_mps_field', mock.words[0x04] == 0x8779)
chip.set_led_current(75)
check_true('led_current_field', mock.words[0x04] == 0x8179)
chip.set_white_channel(True)
check_true('white_on', mock.words[0x04] == 0x0179)
chip.set_white_channel(False)
check_true('white_off', mock.words[0x04] == 0x8179)
chip.set_ps_sunlight_cancel(False)
check_true('sunlight_off', mock.words[0x04] == 0x8178)
chip.set_ps_smart_persistence(False)
check_true('smart_pers_off', mock.words[0x04] == 0x8168)
chip.set_ps_active_force(False)
check_true('active_force_off', mock.words[0x04] == 0x8160)
chip.set_ps_logic_output(True)
check_true('logic_output_on', mock.words[0x04] == 0xC160)
chip.set_ps_logic_output(False)
check_true('logic_output_off', mock.words[0x04] == 0x8160)
check_raises('mps_invalid', ValueError, lambda: chip.set_ps_multi_pulse(3))
check_raises('led_invalid', ValueError, lambda: chip.set_led_current(60))

# --- active force trigger
mock, chip = fresh({0x08: 4321})
chip.set_ps_active_force(True)
value = chip.trigger_ps()
check_true('trigger_writes_trig', mock.word_writes()[-1] == (0x04, 0x800C))
check_true('trigger_returns_data', value == 4321)

# --- PS thresholds and cancellation
mock, chip = fresh()
chip.set_ps_thresholds(300, 60000)
check_true('ps_thresholds_regs', mock.words[0x06] == 300 and mock.words[0x07] == 60000)
check_true('get_ps_thresholds', chip.get_ps_thresholds() == (300, 60000))
chip.set_ps_resolution(12)
check_raises('ps_thresholds_12bit_limit', ValueError, lambda: chip.set_ps_thresholds(0, 4096))
chip.set_ps_thresholds(0, 4095)
check_true('ps_thresholds_12bit_max', mock.words[0x07] == 4095)
chip.set_ps_cancellation(0xABCD)
check_true('ps_cancellation', mock.writes[-1] == bytes([0x05, 0xCD, 0xAB]))
check_raises('ps_cancellation_range', ValueError, lambda: chip.set_ps_cancellation(-1))

# --- identity and status
mock, chip = fresh({0x0B: 0x7300})
check_true('device_id', chip.device_id() == 0x0186)
check_true('status_high_byte', chip.status() == 0x73)
check_true('status_clears', chip.status() == 0)

# --- interrupt enable / disable
mock, chip = fresh()
mock.words[0x00] = 0x0040
mock.words[0x03] = 0x0880
chip.enable_interrupt(m.SOURCE_ALS_HIGH)
check_true('enable_als', mock.words[0x00] == 0x0042)
chip.enable_interrupt(m.SOURCE_PS_CLOSE)
check_true('enable_ps_close', mock.words[0x03] == 0x0980)
chip.enable_interrupt(m.SOURCE_PS_AWAY)
check_true('enable_ps_away', mock.words[0x03] == 0x0B80)
chip.disable_interrupt(m.SOURCE_PS_CLOSE)
check_true('disable_ps_close', mock.words[0x03] == 0x0A80)
chip.disable_interrupt(m.SOURCE_ALS_LOW | m.SOURCE_PS_AWAY)
check_true('disable_als_and_away', mock.words[0x00] == 0x0040 and mock.words[0x03] == 0x0880)
check_raises('enable_invalid_source', ValueError, lambda: chip.enable_interrupt(0x04))
check_raises('enable_zero_source', ValueError, lambda: chip.enable_interrupt(0))
chip.set_ps_logic_output(True)
check_raises('als_refused_in_logic_mode', ValueError, lambda: chip.enable_interrupt(m.SOURCE_ALS_LOW))
chip.enable_interrupt(m.SOURCE_PS_CLOSE)
check_true('ps_allowed_in_logic_mode', mock.words[0x03] & 0x0100 == 0x0100)

# --- poll and callback delivery


class FakePin:
    def __init__(self):
        self.handler = None

    def on_edge(self, handler, edge):
        self.handler = handler

    def off_edge(self, handler):
        self.handler = None


mock, chip = fresh({0x0B: 0x0200})
check_true('poll_interrupt', chip.poll_interrupt() == 0x02)
check_true('poll_interrupt_none', chip.poll_interrupt() == 0)
events = []
pin = FakePin()
chip.on_interrupt(events.append, int_pin=pin)
mock.words[0x0B] = 0x1100
pin.handler()
check_true('callback_flags', events == [0x11])
pin.handler()
check_true('callback_skips_empty', events == [0x11])
chip.off_interrupt()
check_true('off_interrupt', pin.handler is None)

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
