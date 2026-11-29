"""Unit test for the VCNL4200 — runs without hardware using the I2C mock.

The VCNL4200 addresses 16-bit registers by command code (low byte first), so
the test subclasses ``I2CConnectionMock`` with a word store per command and
an INT_FLAG register that clears on read. It verifies the ID check and the
init words, data conversion, every read-modify-write field (with non-zero
neighbours to catch mask bugs), range checks, the PS threshold limit at
12 bit, active-force triggering, the logic-output guard and interrupt
enable / poll / callback delivery.
"""

import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.light.vcnl4200 as m
from periph.chips.light.vcnl4200 import VCNL4200Minimal, VCNL4200Full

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
    """I2C mock with one 16-bit word per command code; 0x0D clears on read."""

    def __init__(self, words=None):
        super().__init__()
        self.words = {0x0E: 0x1058}
        self.words.update(words or {})

    def read_reg(self, reg, length):
        self.writes.append(bytes([reg]))
        word = self.words.get(reg, 0)
        if reg == 0x0D:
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
    return mock, VCNL4200Full(mock)


# --- init: ID check and the three configuration words
mock, chip = fresh()
check_true('init_reads_id', mock.writes[0] == bytes([0x0E]))
check_true('init_words', mock.word_writes() == [(0x00, 0x0100), (0x03, 0x0800), (0x04, 0x0000)])
check_raises('init_raises_on_bad_id', OSError, lambda: VCNL4200Minimal(WordMock({0x0E: 0x0186})))
check_true('init_accepts_version_code', VCNL4200Minimal(WordMock({0x0E: 0x1358})) is not None)
check_true('init_low_byte_first', mock.writes[2] == bytes([0x03, 0x00, 0x08]))
check_true('init_reserved_byte', mock.writes[1] == bytes([0x00, 0x00, 0x01]))

# --- data
mock, chip = fresh({0x08: 0x1234, 0x09: 1000, 0x0A: 777})
check_true('read_proximity', chip.read_proximity() == 0x1234)
check_true('read_lux_default', abs(chip.read_lux() - 24.0) < 1e-9)
check_true('read_als', chip.read_als() == 1000)
check_true('read_white', chip.read_white() == 777)
minimal = VCNL4200Minimal(WordMock({0x09: 65535}))
check_true('minimal_read_lux_max', abs(minimal.read_lux() - 1572.84) < 1e-6)
check_true('als_sensitivity', m.als_sensitivity(400) == 0.003)
check_true('als_max_range', m.als_max_range(400) == 197)
check_true('als_max_range_50', m.als_max_range(50) == 1573)
check_raises('als_sensitivity_invalid', ValueError, lambda: m.als_sensitivity(80))

# --- ALS_CONF fields (neighbour bits and the reserved high byte preserved)
mock, chip = fresh()
mock.words[0x00] = 0x012E  # reserved 0x01, INT_SWITCH=1, PERS=11, INT_EN=1, SD=0
chip.set_als_integration_time(200)
check_true('als_it_field', mock.words[0x00] == 0x01AE)
check_true('als_it_read_back', chip.get_als_integration_time() == 200)
check_true('read_lux_follows_it', abs(chip.read_lux() - 0.0) < 1e-9)
mock.words[0x09] = 4000
check_true('read_lux_200ms', abs(chip.read_lux() - 24.0) < 1e-9)
chip.set_als_persistence(2)
check_true('als_pers_field', mock.words[0x00] == 0x01A6)
chip.als_disable()
check_true('als_disable', mock.words[0x00] == 0x01A7)
chip.als_enable()
check_true('als_enable', mock.words[0x00] == 0x01A6)
chip.set_als_interrupt_channel(False)
check_true('als_int_channel_als', mock.words[0x00] == 0x0186)
chip.set_als_interrupt_channel(True)
check_true('als_int_channel_white', mock.words[0x00] == 0x01A6)
check_raises('als_it_invalid', ValueError, lambda: chip.set_als_integration_time(80))
check_raises('als_pers_invalid', ValueError, lambda: chip.set_als_persistence(3))
mock.words[0x00] = 0x01C0
check_true('get_als_it_400', chip.get_als_integration_time() == 400)

chip.set_als_thresholds(100, 50000)
check_true('als_thresholds_regs', mock.words[0x02] == 100 and mock.words[0x01] == 50000)
check_true('get_als_thresholds', chip.get_als_thresholds() == (100, 50000))
check_raises('als_thresholds_range', ValueError, lambda: chip.set_als_thresholds(0, 65536))

# --- PS_CONF1/2 fields
mock, chip = fresh()
mock.words[0x03] = 0x0B3A  # HD=1, INT=11, PERS=11, IT=101, SD=0
chip.set_ps_duty(160)
check_true('ps_duty_field', mock.words[0x03] == 0x0B3A)
chip.set_ps_duty(1280)
check_true('ps_duty_1280', mock.words[0x03] == 0x0BFA)
chip.set_ps_integration_time(1.5)
check_true('ps_it_field', mock.words[0x03] == 0x0BF2)
chip.set_ps_integration_time(9)
check_true('ps_it_9t', mock.words[0x03] == 0x0BFA)
chip.set_ps_persistence(2)
check_true('ps_pers_field', mock.words[0x03] == 0x0BDA)
chip.set_ps_resolution(12)
check_true('ps_resolution_12', mock.words[0x03] == 0x03DA)
chip.set_ps_resolution(16)
check_true('ps_resolution_16', mock.words[0x03] == 0x0BDA)
chip.ps_disable()
check_true('ps_disable', mock.words[0x03] == 0x0BDB)
chip.ps_enable()
check_true('ps_enable', mock.words[0x03] == 0x0BDA)
check_raises('ps_duty_invalid', ValueError, lambda: chip.set_ps_duty(40))
check_raises('ps_it_invalid', ValueError, lambda: chip.set_ps_integration_time(2.5))
check_raises('ps_pers_invalid', ValueError, lambda: chip.set_ps_persistence(5))
check_raises('ps_resolution_invalid', ValueError, lambda: chip.set_ps_resolution(14))

# --- PS_CONF3 / PS_MS fields
mock, chip = fresh()
mock.words[0x04] = 0x1F1B  # SP=1, SPO=1, LED_I=111, SMART=1, AF=1, SC_ADV=1, SC_EN=1
chip.set_ps_multi_pulse(8)
check_true('ps_mps_field', mock.words[0x04] == 0x1F7B)
chip.set_led_current(75)
check_true('led_current_field', mock.words[0x04] == 0x197B)
chip.set_ps_sunlight(False)
check_true('sunlight_off', mock.words[0x04] == 0x0178)
chip.set_ps_sunlight(True, True, True, True)
check_true('sunlight_all', mock.words[0x04] == 0x197B)
chip.set_ps_sunlight(True, output_ff=True)
check_true('sunlight_cancel_ff', mock.words[0x04] == 0x0979)
chip.set_ps_smart_persistence(False)
check_true('smart_pers_off', mock.words[0x04] == 0x0969)
chip.set_ps_active_force(False)
check_true('active_force_off', mock.words[0x04] == 0x0961)
chip.set_ps_logic_output(True)
check_true('logic_output_on', mock.words[0x04] == 0x2961)
chip.set_ps_logic_output(False)
check_true('logic_output_off', mock.words[0x04] == 0x0961)
check_raises('mps_invalid', ValueError, lambda: chip.set_ps_multi_pulse(3))
check_raises('led_invalid', ValueError, lambda: chip.set_led_current(60))

# --- active force trigger
mock, chip = fresh({0x08: 4321})
chip.set_ps_active_force(True)
value = chip.trigger_ps()
check_true('trigger_writes_trig', mock.word_writes()[-1] == (0x04, 0x000C))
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
mock, chip = fresh({0x0D: 0xF300})
check_true('device_id', chip.device_id() == 0x1058)
check_true('status_high_byte', chip.status() == 0xF3)
check_true('status_clears', chip.status() == 0)
check_true('flag_constants', m.FLAG_PS_SATURATED == 0x80 and m.FLAG_SUNLIGHT_PROTECT == 0x40)

# --- interrupt enable / disable
mock, chip = fresh()
mock.words[0x00] = 0x0140
mock.words[0x03] = 0x0800
chip.enable_interrupt(m.SOURCE_ALS_HIGH)
check_true('enable_als', mock.words[0x00] == 0x0142)
chip.enable_interrupt(m.SOURCE_PS_CLOSE)
check_true('enable_ps_close', mock.words[0x03] == 0x0900)
chip.enable_interrupt(m.SOURCE_PS_AWAY)
check_true('enable_ps_away', mock.words[0x03] == 0x0B00)
chip.disable_interrupt(m.SOURCE_PS_CLOSE)
check_true('disable_ps_close', mock.words[0x03] == 0x0A00)
chip.disable_interrupt(m.SOURCE_ALS_LOW | m.SOURCE_PS_AWAY)
check_true('disable_als_and_away', mock.words[0x00] == 0x0140 and mock.words[0x03] == 0x0800)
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


mock, chip = fresh({0x0D: 0x0200})
check_true('poll_interrupt', chip.poll_interrupt() == 0x02)
check_true('poll_interrupt_none', chip.poll_interrupt() == 0)
events = []
pin = FakePin()
chip.on_interrupt(events.append, int_pin=pin)
mock.words[0x0D] = 0x1100
pin.handler()
check_true('callback_flags', events == [0x11])
pin.handler()
check_true('callback_skips_empty', events == [0x11])
chip.off_interrupt()
check_true('off_interrupt', pin.handler is None)

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
