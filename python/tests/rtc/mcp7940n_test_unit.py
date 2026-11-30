"""Unit test for the MCP7940N — runs without hardware using the I2C mock.

Verifies that the constructor only reads, the BCD calendar with the Sunday =
0 weekday mapping and 12-hour conversion, ST / VBATEN handling in
set_datetime, the battery / power-fail bits, the power-fail time-stamps, the
alarm register encoding (match codes, shared polarity, flags), the MFP
control bits, the trim conversion, the SRAM range, the interrupt flag
handling and argument validation by observing what the driver writes to the
mock connection.
"""

import sys

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.rtc.mcp7940n import (
    MCP7940NMinimal, MCP7940NFull, SOURCE_ALARM0, SOURCE_ALARM1, TRIM_FINE_PPM, TRIM_COARSE_PPM,
)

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


def raises(fn, *args, **kwargs):
    try:
        fn(*args, **kwargs)
    except ValueError:
        return True
    return False


def regw(mock):
    """Register writes only (a read logs its 1-byte pointer write too)."""
    return [list(w) for w in mock.writes if len(w) >= 2]


def reg(mock, r):
    return mock.registers.get(r, 0)


def make():
    mock = I2CConnectionMock()
    mock.set_register(0x00, *([0] * 0x20))
    mock.set_register(0x07, 0x80)
    return mock


# constructor: reads only.
mock = make()
MCP7940NMinimal(mock)
check_true('init_no_write', regw(mock) == [] and len(mock.writes) == 2)

# get_datetime: 2026-11-29 Sun 13:45:07 (WKDAY 1 = Sunday), ST and OSCRUN set.
mock = make()
mock.set_register(0x00, 0x87, 0x45, 0x13, 0x29, 0x29, 0x11, 0x26)
rtc = MCP7940NMinimal(mock)
check_true('get_datetime', rtc.get_datetime() == (2026, 11, 29, 0, 13, 45, 7))
mock.set_register(0x03, 0x07)
check_true('weekday_saturday', rtc.get_datetime()[3] == 6)

# 12-hour mode: 12 AM = 0, 12 PM = 12, 11 PM = 23.
mock.set_register(0x02, 0x52)
check_true('hour_12am', rtc.get_datetime()[4] == 0)
mock.set_register(0x02, 0x72)
check_true('hour_12pm', rtc.get_datetime()[4] == 12)
mock.set_register(0x02, 0x71)
check_true('hour_11pm', rtc.get_datetime()[4] == 23)

# set_datetime: one burst with ST = 1, 24-hour, WKDAY = weekday + 1, VBATEN kept, PWRFAIL cleared.
mock = make()
mock.set_register(0x03, 0x1B)  # PWRFAIL | VBATEN | WKDAY 3
rtc = MCP7940NMinimal(mock)
rtc.set_datetime(2027, 1, 2, 6, 23, 59, 58)
check_true('set_datetime_burst', regw(mock) == [[0x00, 0xD8, 0x59, 0x23, 0x0F, 0x02, 0x01, 0x27]])
mock = make()
rtc = MCP7940NMinimal(mock)
rtc.set_datetime(2000, 12, 31, 0, 0, 0, 0)
check_true('set_datetime_no_vbat', regw(mock) == [[0x00, 0x80, 0x00, 0x00, 0x01, 0x31, 0x12, 0x00]])
check_true('set_datetime_year_range', raises(rtc.set_datetime, 2100, 1, 1, 0, 0, 0, 0)
           and raises(rtc.set_datetime, 1999, 1, 1, 0, 0, 0, 0))
check_true('set_datetime_weekday_range', raises(rtc.set_datetime, 2027, 1, 1, 7, 0, 0, 0))
check_true('set_datetime_hour_range', raises(rtc.set_datetime, 2027, 1, 1, 0, 24, 0, 0))
n = len(mock.writes)
check_true('set_datetime_invalid_no_write', raises(rtc.set_datetime, 2027, 13, 1, 0, 0, 0, 0)
           and len(mock.writes) == n)

# Full: oscillator, battery, power fail, leap year.
mock = make()
mock.set_register(0x00, 0x45)
mock.set_register(0x03, 0x14)  # PWRFAIL | WKDAY 4
rtc = MCP7940NFull(mock)
check_true('oscillator_not_running', not rtc.oscillator_running())
mock.set_register(0x03, 0x34)
check_true('oscillator_running', rtc.oscillator_running())
rtc.start_oscillator()
check_true('start_oscillator', reg(mock, 0x00) == 0xC5)
rtc.stop_oscillator()
check_true('stop_oscillator', reg(mock, 0x00) == 0x45)
check_true('power_failed', rtc.power_failed())
rtc.enable_battery(True)
check_true('enable_battery', reg(mock, 0x03) == 0x2C)
check_true('power_fail_cleared_by_battery', not rtc.power_failed())
rtc.enable_battery(False)
check_true('disable_battery', reg(mock, 0x03) == 0x24)
mock.set_register(0x03, 0x1C)
rtc.clear_power_fail()
check_true('clear_power_fail', reg(mock, 0x03) == 0x0C)
mock.set_register(0x05, 0x22)
check_true('leap_year', rtc.is_leap_year())
mock.set_register(0x05, 0x02)
check_true('not_leap_year', not rtc.is_leap_year())

# Power-fail time-stamps: down 03-14 09:26 (WKDAY 3 in bits 7:5), up 03-15 21:05 (12-hour 9 PM).
mock.set_register(0x18, 0x26, 0x09, 0x14, 0x63, 0x05, 0x69, 0x15, 0x63)
check_true('power_fail_times', rtc.read_power_fail_times() ==
           {'power_down': (3, 14, 9, 26), 'power_up': (3, 15, 21, 5)})

# Alarm 0, match all, active low.
mock = make()
rtc = MCP7940NFull(mock)
rtc.set_alarm(0, second=30, minute=15, hour=7, weekday=1, date=24, month=12)
check_true('alarm0_regs', [reg(mock, r) for r in range(0x0A, 0x10)] == [0x30, 0x15, 0x07, 0x72, 0x24, 0x12])
check_true('alarm0_enabled', reg(mock, 0x07) == 0x90)
a = rtc.get_alarm(0)
check_true('get_alarm0', a == {'second': 30, 'minute': 15, 'hour': 7, 'weekday': 1, 'date': 24,
                               'month': 12, 'match': 'all', 'active_high': False, 'flag': False,
                               'enabled': True})

# Alarm 1, match seconds, active high: ALMPOL goes into ALM0WKDAY, ALM0IF kept.
mock.set_register(0x0D, 0x7A)  # alarm 0 weekday with ALM0IF set
rtc.set_alarm(1, second=5, match='seconds', active_high=True)
check_true('alarm1_regs', [reg(mock, r) for r in range(0x11, 0x17)] == [0x05, 0x00, 0x00, 0x01, 0x01, 0x01])
check_true('alarm_polarity_shared', reg(mock, 0x0D) == 0xFA)
check_true('alarm1_enabled', reg(mock, 0x07) == 0xB0)
check_true('alarm1_match', rtc.get_alarm(1)['match'] == 'seconds')

# Match codes.
for code, (match, kwargs) in enumerate([('seconds', {'second': 0}), ('minutes', {'minute': 0}),
                                        ('hours', {'hour': 0}), ('weekday', {'weekday': 0}),
                                        ('date', {'date': 1})]):
    rtc.set_alarm(0, match=match, **kwargs)
    check_true('match_code_' + match, (reg(mock, 0x0D) & 0x70) >> 4 == code)
mock.set_register(0x0D, 0x51)
check_true('match_reserved', rtc.get_alarm(0)['match'] is None)

# Alarm validation.
n = len(mock.writes)
check_true('alarm_bad_index', raises(rtc.set_alarm, 2, second=0, match='seconds'))
check_true('alarm_bad_match', raises(rtc.set_alarm, 0, second=0, match='years'))
check_true('alarm_missing_field', raises(rtc.set_alarm, 0, minute=1, match='seconds'))
check_true('alarm_all_needs_fields', raises(rtc.set_alarm, 0, second=0, minute=0, hour=0))
check_true('alarm_bad_value', raises(rtc.set_alarm, 0, hour=24, match='hours'))
check_true('alarm_invalid_no_write', len(mock.writes) == n)

# Alarm flags.
mock.set_register(0x0D, 0x7B)
check_true('alarm_flag', rtc.alarm_flag(0) and not rtc.alarm_flag(1))
rtc.clear_alarm_flag(0)
check_true('clear_alarm_flag', reg(mock, 0x0D) == 0x73)
mock.set_register(0x07, 0xB0)
rtc.disable_alarm(1)
check_true('disable_alarm', reg(mock, 0x07) == 0x90)
check_true('alarm_flag_bad_index', raises(rtc.alarm_flag, 3))

# Square wave, output, external clock.
mock.set_register(0x07, 0xB4)
rtc.set_square_wave(4096)
check_true('square_wave_4096', reg(mock, 0x07) == 0xC1)
rtc.set_square_wave(64)
check_true('square_wave_64', reg(mock, 0x07) == 0xC4)
rtc.set_square_wave(1)
check_true('square_wave_1', reg(mock, 0x07) == 0xC0)
rtc.set_square_wave(None)
check_true('square_wave_off', reg(mock, 0x07) == 0x80)
check_true('square_wave_bad', raises(rtc.set_square_wave, 2))
rtc.set_output(False)
check_true('output_low', reg(mock, 0x07) == 0x00)
rtc.set_output(True)
check_true('output_high', reg(mock, 0x07) == 0x80)
rtc.use_external_clock(True)
check_true('external_clock', reg(mock, 0x07) == 0x88)
rtc.use_external_clock(False)
check_true('crystal', reg(mock, 0x07) == 0x80)

# Trim.
rtc.set_trim(10.0)
check_true('trim_plus_10', reg(mock, 0x08) == 0x8A and reg(mock, 0x07) == 0x80)
check_true('trim_read', abs(rtc.get_trim() - 10 * TRIM_FINE_PPM) < 1e-9)
rtc.set_trim(-5.2)
check_true('trim_minus', reg(mock, 0x08) == 0x05)
check_true('trim_read_minus', abs(rtc.get_trim() + 5 * TRIM_FINE_PPM) < 1e-9)
rtc.set_trim(0)
check_true('trim_zero', reg(mock, 0x08) == 0x00)
rtc.set_trim(2 * TRIM_COARSE_PPM, coarse=True)
check_true('trim_coarse', reg(mock, 0x08) == 0x82 and reg(mock, 0x07) == 0x84)
check_true('trim_coarse_read', abs(rtc.get_trim() - 2 * TRIM_COARSE_PPM) < 1e-6)
check_true('trim_range', raises(rtc.set_trim, 130.0) and not raises(rtc.set_trim, -129.0))
check_true('trim_step', abs(TRIM_FINE_PPM - 1.0173) < 1e-4)

# SRAM.
rtc.write_sram(0, b'\x01\x02\x03')
check_true('sram_write', [reg(mock, r) for r in (0x20, 0x21, 0x22)] == [1, 2, 3])
check_true('sram_read', rtc.read_sram(1, 2) == b'\x02\x03')
rtc.write_sram(63, b'\xAA')
check_true('sram_last', reg(mock, 0x5F) == 0xAA)
check_true('sram_range', raises(rtc.read_sram, 64, 1) and raises(rtc.read_sram, 60, 5)
           and raises(rtc.write_sram, 63, b'\x00\x00') and raises(rtc.read_sram, 0, 0))

# Interrupts.
mock = make()
rtc = MCP7940NFull(mock)
mock.set_register(0x07, 0x40)
rtc.enable_interrupt(SOURCE_ALARM0 | SOURCE_ALARM1)
check_true('enable_interrupt', reg(mock, 0x07) == 0x30)
rtc.disable_interrupt(SOURCE_ALARM1)
check_true('disable_interrupt', reg(mock, 0x07) == 0x10)
check_true('interrupt_bad_source', raises(rtc.enable_interrupt, 0) and raises(rtc.disable_interrupt, 4))
mock.set_register(0x0D, 0xF9)
mock.set_register(0x14, 0x09)
check_true('poll_interrupt', rtc.poll_interrupt() == SOURCE_ALARM0 | SOURCE_ALARM1)
check_true('poll_clears', reg(mock, 0x0D) == 0xF1 and reg(mock, 0x14) == 0x01)
check_true('poll_empty', rtc.poll_interrupt() == 0)


class FakePin:
    def __init__(self):
        self.handler = None
        self.edge = None

    def on_edge(self, handler, edge):
        self.handler = handler
        self.edge = edge

    def off_edge(self, handler):
        self.handler = None


from periph.connection.input_pin import InputPin  # noqa: E402

pin = FakePin()
got = []
mock.set_register(0x0D, 0x80)  # ALMPOL = 1 -> rising edge
rtc.on_interrupt(got.append, int_pin=pin)
check_true('on_interrupt_rising', pin.edge == InputPin.RISING)
mock.set_register(0x14, 0x08)
pin.handler()
check_true('callback_flags', got == [SOURCE_ALARM1])
rtc.off_interrupt()
check_true('off_interrupt', pin.handler is None)
mock.set_register(0x0D, 0x00)
rtc.on_interrupt(got.append, int_pin=pin)
check_true('on_interrupt_falling', pin.edge == InputPin.FALLING)
rtc.off_interrupt()

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
