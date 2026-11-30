"""Unit test for the MAX31341 — runs without hardware using the I2C mock.

Verifies the init sequence (revision check, leaving reset, starting the
oscillator), the BCD calendar with the century bit, the Set_RTC pulse, the
alarm mask encoding, the timer/square-wave/external-clock/power-management
bit handling, the clear-on-read flag bookkeeping, the RAM range and argument
validation by observing what the driver writes to the mock connection.
"""

import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.rtc.max31341 as max31341
from periph.chips.rtc.max31341 import (
    MAX31341Minimal, MAX31341Full, SOURCE_ALARM1, SOURCE_ALARM2, SOURCE_TIMER,
    SOURCE_DIGITAL, SOURCE_ANALOG, STATUS_OSC_STOP,
)

delays = []
max31341._delay_ms = lambda ms: delays.append(ms)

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


def make(cfg1=0x0E, cfg2=0x0C, revid=0x10):
    mock = I2CConnectionMock()
    mock.set_register(0x00, cfg1, cfg2, 0, 0, 0, 0)
    mock.set_register(0x59, revid)
    return mock


def reg(mock, r):
    return mock.registers.get(r, 0)


# init from the power-up state: SWRSTN = 1, OSCONZ = 0, other bits kept.
mock = make()
MAX31341Minimal(mock)
check_true('init_leaves_reset', regw(mock) == [[0x00, 0x07]])

# init on a running clock: no writes at all.
mock = make(cfg1=0x07)
MAX31341Minimal(mock)
check_true('init_running_no_write', regw(mock) == [])

# init restores Rd_RTC.
mock = make(cfg1=0x07, cfg2=0x08)
MAX31341Minimal(mock)
check_true('init_sets_rd_rtc', regw(mock) == [[0x01, 0x0C]])

# wrong revision raises.
check_true('init_bad_revid', raises(MAX31341Minimal, make(revid=0x20)))

# get_datetime: 2026-11-30 Mon 13:45:07.
mock = make(cfg1=0x07)
mock.set_register(0x06, 0x07, 0x45, 0x13, 0x01, 0x30, 0x11, 0x26)
rtc = MAX31341Minimal(mock)
check_true('get_datetime', rtc.get_datetime() == (2026, 11, 30, 1, 13, 45, 7))

# century bit adds 100 years.
mock.set_register(0x0B, 0x82, 0x05)
check_true('get_datetime_century', rtc.get_datetime()[:2] == (2105, 2))

# set_datetime: one burst, then Set_RTC 1, 10 ms, 0.
mock = make(cfg1=0x07)
rtc = MAX31341Minimal(mock)
delays.clear()
rtc.set_datetime(2026, 11, 30, 1, 23, 59, 58)
w = regw(mock)
check_true('set_datetime_burst', w[0] == [0x06, 0x58, 0x59, 0x23, 0x01, 0x30, 0x11, 0x26])
check_true('set_datetime_set_rtc_pulse', w[1:] == [[0x01, 0x0E], [0x01, 0x0C]] and delays == [10])

mock = make(cfg1=0x07)
rtc = MAX31341Minimal(mock)
rtc.set_datetime(2199, 12, 31, 7, 0, 0, 0)
check_true('set_datetime_century', regw(mock)[0] == [0x06, 0x00, 0x00, 0x00, 0x07, 0x31, 0x92, 0x99])
check_true('set_datetime_range', raises(rtc.set_datetime, 1999, 1, 1, 1, 0, 0, 0)
           and raises(rtc.set_datetime, 2200, 1, 1, 1, 0, 0, 0)
           and raises(rtc.set_datetime, 2026, 13, 1, 1, 0, 0, 0)
           and raises(rtc.set_datetime, 2026, 1, 1, 0, 0, 0, 0)
           and raises(rtc.set_datetime, 2026, 1, 1, 1, 24, 0, 0))

# --- Full -----------------------------------------------------------------------
mock = make(cfg1=0x07)
rtc = MAX31341Full(mock)

# flag bookkeeping: OSF read keeps A1F for alarm_flag(1).
mock.set_register(0x05, STATUS_OSC_STOP | SOURCE_ALARM1)
check_true('oscillator_stopped_true', rtc.oscillator_stopped() is True)
mock.set_register(0x05, 0x00)  # read-to-clear
check_true('oscillator_stopped_consumed', rtc.oscillator_stopped() is False)
check_true('alarm_flag_kept', rtc.alarm_flag(1) is True)
check_true('alarm_flag_consumed', rtc.alarm_flag(1) is False)
mock.set_register(0x05, SOURCE_TIMER)
check_true('alarm2_flag_false', rtc.alarm_flag(2) is False)
mock.set_register(0x05, SOURCE_ALARM2)
check_true('clear_flags_merged', rtc.clear_flags() == SOURCE_TIMER | SOURCE_ALARM2)
mock.set_register(0x05, 0x00)
check_true('clear_flags_empty', rtc.poll_interrupt() == 0)

# oscillator control and soft reset.
mock.writes.clear()
rtc.stop_oscillator()
rtc.start_oscillator()
rtc.soft_reset()
check_true('oscillator_and_reset', regw(mock) == [[0x00, 0x0F], [0x00, 0x07], [0x00, 0x06], [0x00, 0x07]])

# alarm 1: hour/minute/second match.
mock.writes.clear()
rtc.set_alarm(1, second=30, minute=15, hour=7)
w = regw(mock)
check_true('set_alarm1_hms', w[0] == [0x0D, 0x30, 0x15, 0x07, 0x80] and reg(mock, 0x04) & 0x01)
check_true('get_alarm1_hms', rtc.get_alarm(1) == {'second': 30, 'minute': 15, 'hour': 7, 'day': None, 'date': None})

# alarm 1: day-of-week match.
mock.writes.clear()
rtc.set_alarm(1, second=0, minute=0, hour=12, day=5)
check_true('set_alarm1_day', regw(mock)[0] == [0x0D, 0x00, 0x00, 0x12, 0x45])
check_true('get_alarm1_day', rtc.get_alarm(1) == {'second': 0, 'minute': 0, 'hour': 12, 'day': 5, 'date': None})

# alarm 1: every second.
mock.writes.clear()
rtc.set_alarm(1)
check_true('set_alarm1_every_second', regw(mock)[0] == [0x0D, 0x80, 0x80, 0x80, 0x80])

# alarm 2: date match.
mock.writes.clear()
rtc.set_alarm(2, minute=5, hour=6, date=31)
check_true('set_alarm2_date', regw(mock)[0] == [0x11, 0x05, 0x06, 0x31] and reg(mock, 0x04) & 0x02)
check_true('get_alarm2_date', rtc.get_alarm(2) == {'second': None, 'minute': 5, 'hour': 6, 'day': None, 'date': 31})

rtc.disable_alarm(2)
check_true('disable_alarm2', reg(mock, 0x04) & 0x03 == 0x01)
check_true('alarm_invalid', raises(rtc.set_alarm, 3)
           and raises(rtc.set_alarm, 2, second=1)
           and raises(rtc.set_alarm, 1, minute=1)               # gap: second masked
           and raises(rtc.set_alarm, 1, 0, 0, 0, day=1, date=1)
           and raises(rtc.set_alarm, 1, second=60)
           and raises(rtc.set_alarm, 2, minute=0, hour=0, day=8)
           and raises(rtc.get_alarm, 0)
           and raises(rtc.alarm_flag, 3))

# square wave.
mock.writes.clear()
rtc.set_square_wave(1)
check_true('square_wave_1hz', reg(mock, 0x00) == 0x01)
rtc.set_square_wave(8192)
check_true('square_wave_8192', reg(mock, 0x00) == 0x05)
rtc.set_square_wave(None)
check_true('square_wave_off', reg(mock, 0x00) == 0x45)
check_true('square_wave_invalid', raises(rtc.set_square_wave, 2))

# external clock.
mock.set_register(0x00, 0x07)
rtc.set_external_clock(50)
check_true('ext_clock_50', reg(mock, 0x00) == 0x97 and reg(mock, 0x58) == 0x01)
rtc.set_external_clock(1)
check_true('ext_clock_1', reg(mock, 0x00) == 0x87 and reg(mock, 0x58) == 0x00)
rtc.set_external_clock(None)
check_true('ext_clock_off', reg(mock, 0x00) == 0x07 and reg(mock, 0x58) == 0x02)
check_true('ext_clock_invalid', raises(rtc.set_external_clock, 100))

# countdown timer: reset, init, start.
mock.writes.clear()
rtc.set_timer(32, 16, repeat=True)
check_true('set_timer_sequence', regw(mock) == [[0x03, 0x07], [0x15, 32], [0x03, 0x17]])
rtc.pause_timer()
check_true('pause_timer', reg(mock, 0x03) == 0x37)
rtc.resume_timer()
check_true('resume_timer', reg(mock, 0x03) == 0x17)
rtc.stop_timer()
check_true('stop_timer', reg(mock, 0x03) == 0x07)
mock.set_register(0x14, 0x2A)
check_true('read_timer', rtc.read_timer() == 0x2A)
check_true('timer_invalid', raises(rtc.set_timer, 0, 16) and raises(rtc.set_timer, 256, 16)
           and raises(rtc.set_timer, 10, 100))

# comparator and power management.
mock.set_register(0x56, 0x0D)
rtc.set_comparator(2.0, rising=True)
check_true('comparator', reg(mock, 0x56) == 0x0C and reg(mock, 0x01) & 0x30 == 0x20 and reg(mock, 0x02) & 0x40)
rtc.set_comparator(1.3)
check_true('comparator_falling', reg(mock, 0x01) & 0x30 == 0x00 and not reg(mock, 0x02) & 0x40)
check_true('comparator_invalid', raises(rtc.set_comparator, 1.5))
rtc.set_power_management()
check_true('power_management_auto', reg(mock, 0x56) == 0x01)
rtc.set_power_management(True)
check_true('power_management_backup', reg(mock, 0x56) == 0x0D)
rtc.set_power_management(False)
check_true('power_management_vcc', reg(mock, 0x56) == 0x05)

# trickle charger.
rtc.set_trickle_charger(3)
check_true('trickle_3k', reg(mock, 0x57) == 0x08)
rtc.set_trickle_charger(11, diode=True)
check_true('trickle_11k_diode', reg(mock, 0x57) == 0x0F)
rtc.set_trickle_charger(None)
check_true('trickle_off', reg(mock, 0x57) == 0x00)
check_true('trickle_invalid', raises(rtc.set_trickle_charger, 4))

# digital input polarity and bus timeout.
rtc.set_digital_interrupt_polarity(True)
check_true('eip1_rising', reg(mock, 0x02) & 0x20)
rtc.set_digital_interrupt_polarity(False)
check_true('eip1_falling', not reg(mock, 0x02) & 0x20)
mock.set_register(0x01, 0x0C)
rtc.set_timeout(False)
check_true('timeout_off', reg(mock, 0x01) == 0x04)
rtc.set_timeout(True)
check_true('timeout_on', reg(mock, 0x01) == 0x0C)

# data retention: DATA_RETEN first, then OSCONZ.
mock.writes.clear()
rtc.enter_data_retention()
rtc.exit_data_retention()
check_true('data_retention', regw(mock) == [[0x01, 0x4C], [0x00, 0x0F], [0x01, 0x0C], [0x00, 0x07]])

# RAM.
mock.writes.clear()
rtc.write_ram(60, b'abcd')
check_true('write_ram', regw(mock) == [[0x52, 0x61, 0x62, 0x63, 0x64]])
check_true('read_ram', rtc.read_ram(60, 4) == b'abcd')
check_true('ram_invalid', raises(rtc.read_ram, 61, 4) and raises(rtc.read_ram, 64, 1)
           and raises(rtc.read_ram, 0, 0) and raises(rtc.write_ram, 63, b'ab'))

check_true('revision', rtc.revision() == 0x1)

# interrupt enable: Int_en bits + INTCN.
mock.set_register(0x00, 0x07)
mock.set_register(0x04, 0x00)
rtc.enable_interrupt(SOURCE_TIMER | SOURCE_DIGITAL | SOURCE_ANALOG)
check_true('enable_interrupt', reg(mock, 0x04) == 0x34 and reg(mock, 0x00) == 0x47)
rtc.disable_interrupt(SOURCE_DIGITAL)
check_true('disable_interrupt', reg(mock, 0x04) == 0x24)
check_true('interrupt_invalid', raises(rtc.enable_interrupt, 0) and raises(rtc.enable_interrupt, 0x08)
           and raises(rtc.disable_interrupt, 0x40))

# callback delivery through the handler.
got = []
rtc._callback = got.append
mock.set_register(0x05, SOURCE_ALARM2)
rtc._int_handler()
mock.set_register(0x05, 0x00)
rtc._int_handler()
check_true('callback_status', got == [SOURCE_ALARM2])

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
