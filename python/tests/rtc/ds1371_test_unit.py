"""Unit test for the DS1371 — runs without hardware using the I2C mock.

Verifies the little-endian counter encoding, the Unix-time calendar
conversion, the CONTROL/STATUS bit handling for the square wave, alarm,
watchdog and interrupt API, and argument validation by observing what the
driver writes to the mock connection.
"""

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.rtc.ds1371 import (
    DS1371Minimal, DS1371Full, SOURCE_ALARM, SOURCE_WATCHDOG,
    STATUS_ALARM, STATUS_OSC_STOP, seconds_to_datetime, datetime_to_seconds,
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


def raises(fn, *args):
    try:
        fn(*args)
    except ValueError:
        return True
    return False


def regw(mock):
    """Register writes only (a read logs its 1-byte pointer write too)."""
    return [list(w) for w in mock.writes if len(w) >= 2]


def make(control=0x06, status=0x80):
    mock = I2CConnectionMock()
    mock.set_register(0x00, 0, 0, 0, 0, 0, 0, 0, control, status)
    return mock


# get_seconds: little-endian 32-bit (0x6B3E1C80 = 1799232640).
mock = make()
mock.set_register(0x00, 0x80, 0x1C, 0x3E, 0x6B)
rtc = DS1371Minimal(mock)
check_true('get_seconds_little_endian', rtc.get_seconds() == 0x6B3E1C80)

# set_seconds: one 4-byte write at 0x00, then STATUS = 0x01 (OSF cleared, AF kept).
mock = make()
rtc = DS1371Minimal(mock)
rtc.set_seconds(0x12345678)
check_true('set_seconds_bytes', [0x00, 0x78, 0x56, 0x34, 0x12] in [list(w) for w in mock.writes])
check_true('set_seconds_clears_osf', list(mock.writes[-1]) == [0x08, 0x01])
check_true('set_seconds_range', raises(rtc.set_seconds, -1) and raises(rtc.set_seconds, 1 << 32))

# Calendar conversion.
check_true('epoch', seconds_to_datetime(0) == (1970, 1, 1, 4, 0, 0, 0))
check_true('y2k38', seconds_to_datetime(0x7FFFFFFF) == (2038, 1, 19, 2, 3, 14, 7))
check_true('max', seconds_to_datetime(0xFFFFFFFF) == (2106, 2, 7, 7, 6, 28, 15))
check_true('leap_day', seconds_to_datetime(951782400) == (2000, 2, 29, 2, 0, 0, 0))
check_true('to_seconds', datetime_to_seconds(2027, 1, 1, 12, 0, 0) == 1798804800)
check_true('to_seconds_max', datetime_to_seconds(2106, 2, 7, 6, 28, 15) == 0xFFFFFFFF)
check_true('to_seconds_overflow', raises(datetime_to_seconds, 2106, 2, 7, 6, 28, 16))
check_true('to_seconds_bad_day', raises(datetime_to_seconds, 2027, 2, 29, 0, 0, 0))
check_true('to_seconds_before_epoch', raises(datetime_to_seconds, 1969, 12, 31, 0, 0, 0))

# get_datetime / set_datetime through the mock.
mock = make()
mock.set_register(0x00, 0xC0, 0x87, 0x37, 0x6B)  # 0x6B3787C0 = 1798801344 = 2027-01-01T11:02:24Z
rtc = DS1371Minimal(mock)
check_true('get_datetime', rtc.get_datetime() == (2027, 1, 1, 5, 11, 2, 24))
rtc.set_datetime(2027, 1, 1, 5, 12, 0, 0)
check_true('set_datetime_counter', rtc.get_seconds() == 1798804800)
check_true('set_datetime_bad_weekday', raises(rtc.set_datetime, 2027, 1, 1, 0, 12, 0, 0))

# init performs no writes.
mock = make()
DS1371Full(mock)
check_true('init_no_writes', regw(mock) == [])

# Oscillator flag and control.
mock = make(control=0x06, status=0x81)
rtc = DS1371Full(mock)
check_true('oscillator_stopped', rtc.oscillator_stopped())
rtc.clear_oscillator_flag()
check_true('clear_oscillator_flag', list(mock.writes[-1]) == [0x08, 0x01])
rtc.stop_oscillator()
check_true('stop_oscillator', mock.registers[0x07] == 0x86)
rtc.start_oscillator()
check_true('start_oscillator', mock.registers[0x07] == 0x06)

# Square wave.
rtc.set_square_wave(4096)
check_true('square_wave_4096', mock.registers[0x07] == 0x02)
rtc.set_square_wave(None)
check_true('square_wave_off', mock.registers[0x07] == 0x0A)
check_true('square_wave_bad', raises(rtc.set_square_wave, 2))

# Alarm: WACE cleared before the counter write, set after.
mock = make(control=0x66)
rtc = DS1371Full(mock)
rtc.set_alarm(5)
w = regw(mock)
check_true('alarm_sequence', w == [[0x07, 0x06], [0x04, 5, 0, 0], [0x07, 0x4F]])
rtc.set_alarm(0x123456, False)
check_true('alarm_no_interrupt', mock.registers[0x07] == 0x4E
           and [0x04, 0x56, 0x34, 0x12] in [list(x) for x in mock.writes])
check_true('alarm_range', raises(rtc.set_alarm, 0) and raises(rtc.set_alarm, 0x1000000))

# Watchdog: WD/ALM set, WACE toggled 0 -> 1, INTCN = AIE = 1.
mock = make(control=0x46)
rtc = DS1371Full(mock)
rtc.set_watchdog(2048)
w = regw(mock)
check_true('watchdog_sequence', w == [[0x07, 0x26], [0x04, 0x00, 0x08, 0x00], [0x07, 0x6F]])
check_true('get_watchdog', rtc.get_watchdog() == 2048)
check_true('watchdog_range', raises(rtc.set_watchdog, 0))
rtc.disable_alarm()
check_true('disable_alarm', mock.registers[0x07] == 0x2E)

# RAM.
rtc.write_ram(b'\x01\x02\x03')
check_true('ram_roundtrip', rtc.read_ram() == b'\x01\x02\x03')
check_true('ram_length', raises(rtc.write_ram, b'\x01\x02'))

# Alarm flag.
mock = make(status=0x81)
rtc = DS1371Full(mock)
check_true('alarm_flag', rtc.alarm_flag())
rtc.clear_alarm_flag()
check_true('clear_alarm_flag_keeps_osf', mock.registers[0x08] == 0x80)

# poll_interrupt: returns the pre-clear byte, clears AF only when set.
mock = make(status=0x01)
rtc = DS1371Full(mock)
check_true('poll_interrupt_status', rtc.poll_interrupt() == STATUS_ALARM)
check_true('poll_interrupt_cleared', mock.registers[0x08] == 0x00)
n = len(regw(mock))
check_true('poll_interrupt_idle', rtc.poll_interrupt() == 0 and len(regw(mock)) == n)
mock = make(status=0x80)
check_true('poll_interrupt_osf', DS1371Full(mock).poll_interrupt() == STATUS_OSC_STOP)

# enable/disable_interrupt.
mock = make(control=0x06)
rtc = DS1371Full(mock)
rtc.enable_interrupt(SOURCE_WATCHDOG)
check_true('enable_watchdog', regw(mock) == [[0x07, 0x26], [0x07, 0x6F]])
rtc.enable_interrupt(SOURCE_ALARM)
check_true('enable_alarm', mock.registers[0x07] == 0x4F)
rtc.disable_interrupt(SOURCE_ALARM)
check_true('disable_interrupt', mock.registers[0x07] == 0x06)
check_true('interrupt_bad_source', raises(rtc.enable_interrupt, 3) and raises(rtc.disable_interrupt, 0))

# on_interrupt via an explicit pin: callback gets the STATUS byte only when AF is set.
class FakePin:
    def on_edge(self, handler, edge):
        self.handler = handler

    def off_edge(self, handler):
        self.handler = None


mock = make(status=0x01)
rtc = DS1371Full(mock)
pin = FakePin()
got = []
rtc.on_interrupt(got.append, pin)
pin.handler()
pin.handler()
check_true('on_interrupt_callback', got == [0x01])
rtc.off_interrupt()
check_true('off_interrupt', pin.handler is None)

print('===DONE: %d passed, %d failed===' % (passed, failed))
