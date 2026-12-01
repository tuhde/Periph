"""Unit test for the PCF8573 — runs without hardware using the I2C mock.

Verifies the mode-pointer bytes, BCD conversion and field masks, the
execute-address bursts for time and alarm, the single-byte control
commands, the flags decoding and the COMP poll/clear by observing what the
driver writes to the mock.
"""

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.rtc.pcf8573 import (
    PCF8573Minimal, PCF8573Full, I2C_ADDRESS,
    FLAG_POWF, FLAG_COMP, FLAG_NODA, FLAG_SEC, FLAG_MIN,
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


def expect_value_error(label, fn):
    try:
        fn()
        check_true(label, False)
    except ValueError:
        check_true(label, True)


check_true('address', I2C_ADDRESS == 0x68)
check_true('flag_bits', (FLAG_POWF, FLAG_COMP, FLAG_NODA, FLAG_SEC, FLAG_MIN)
           == (0x01, 0x02, 0x04, 0x08, 0x10))

# init: no bus access.
mock = I2CConnectionMock()
PCF8573Minimal(mock)
PCF8573Full(mock)
check_true('init_no_bus_access', mock.writes == [])

# get_time: hours, minutes, days, months from mode pointer 0x00; unused bits masked.
mock = I2CConnectionMock()
mock.set_register(0x00, 0xD4, 0xB0, 0xE3, 0xE9)
rtc = PCF8573Minimal(mock)
check_true('get_time', rtc.get_time() == (9, 23, 14, 30))
check_true('get_time_mode_pointer', mock.writes == [bytes([0x00])])

# set_time: one 4-byte BCD write at 0x00, then the prescaler reset 0x20.
mock = I2CConnectionMock()
rtc = PCF8573Minimal(mock)
rtc.set_time(12, 31, 23, 59)
check_true('set_time_writes', mock.writes == [bytes([0x00, 0x23, 0x59, 0x31, 0x12]), bytes([0x20])])
check_true('set_time_roundtrip', rtc.get_time() == (12, 31, 23, 59))
expect_value_error('set_time_rejects_month_0', lambda: rtc.set_time(0, 1, 0, 0))
expect_value_error('set_time_rejects_month_13', lambda: rtc.set_time(13, 1, 0, 0))
expect_value_error('set_time_rejects_day_0', lambda: rtc.set_time(1, 0, 0, 0))
expect_value_error('set_time_rejects_day_32', lambda: rtc.set_time(1, 32, 0, 0))
expect_value_error('set_time_rejects_hour_24', lambda: rtc.set_time(1, 1, 24, 0))
expect_value_error('set_time_rejects_minute_60', lambda: rtc.set_time(1, 1, 0, 60))
check_true('set_time_rejected_no_write', len(mock.writes) == 3)

# Flags.
mock = I2CConnectionMock()
rtc = PCF8573Full(mock)
mock.set_register(0x10, 0x01)
check_true('power_failed_true', rtc.power_failed())
check_true('power_failed_mode_pointer', mock.writes[-1] == bytes([0x10]))
mock.set_register(0x10, 0x1E)
check_true('power_failed_false', not rtc.power_failed())
check_true('read_flags_all_but_powf', rtc.read_flags() == (True, True, False, True, True))
mock.set_register(0x10, 0x05)
check_true('read_flags_noda_powf', rtc.read_flags() == (True, False, True, False, False))
mock.set_register(0x10, 0x02)
check_true('alarm_flag_true', rtc.alarm_flag())
mock.set_register(0x10, 0x1D)
check_true('alarm_flag_false', not rtc.alarm_flag())

# clear_power_failed: reads the time and writes it back unchanged.
mock = I2CConnectionMock()
rtc = PCF8573Full(mock)
mock.set_register(0x00, 0x07, 0x45, 0x28, 0x02)
rtc.clear_power_failed()
check_true('clear_power_failed', mock.writes == [bytes([0x00]), bytes([0x00, 0x07, 0x45, 0x28, 0x02])])

# Alarm.
mock = I2CConnectionMock()
rtc = PCF8573Full(mock)
rtc.set_alarm(2, 29, 6, 5)
check_true('set_alarm_write', mock.writes == [bytes([0x04, 0x06, 0x05, 0x29, 0x02])])
check_true('get_alarm', rtc.get_alarm() == (2, 29, 6, 5))
check_true('get_alarm_mode_pointer', mock.writes[-1] == bytes([0x04]))
expect_value_error('set_alarm_rejects_hour_25', lambda: rtc.set_alarm(1, 1, 25, 0))

# Single-byte controls.
mock = I2CConnectionMock()
rtc = PCF8573Full(mock)
rtc.set_compare_date(True)
rtc.set_compare_date(False)
rtc.clear_alarm_flag()
rtc.adjust_time()
rtc.reset_prescaler()
check_true('controls', mock.writes == [bytes([0x40]), bytes([0x50]), bytes([0x60]),
                                       bytes([0x30]), bytes([0x20])])
check_true('controls_bits_7_3_zero', all(w[0] & 0x88 == 0 for w in mock.writes))

# set_day: execute address 0x02, one BCD byte.
mock = I2CConnectionMock()
rtc = PCF8573Full(mock)
rtc.set_day(29)
check_true('set_day', mock.writes == [bytes([0x02, 0x29])])
expect_value_error('set_day_rejects_0', lambda: rtc.set_day(0))
expect_value_error('set_day_rejects_32', lambda: rtc.set_day(32))

# poll_interrupt: clears COMP only when it is set.
mock = I2CConnectionMock()
rtc = PCF8573Full(mock)
mock.set_register(0x10, 0x00)
check_true('poll_interrupt_none', rtc.poll_interrupt() is False)
check_true('poll_interrupt_none_no_clear', mock.writes == [bytes([0x10])])
mock.set_register(0x10, 0x0A)
check_true('poll_interrupt_comp', rtc.poll_interrupt() is True)
check_true('poll_interrupt_clears', mock.writes[-1] == bytes([0x60]))


# on_interrupt with an injected pin: rising edge, callback gets the flags byte.
class FakePin:
    def __init__(self):
        self.handler = None
        self.edge = None

    def on_edge(self, handler, edge):
        self.handler = handler
        self.edge = edge

    def off_edge(self, handler):
        self.handler = None


from periph.connection.input_pin import InputPin
mock = I2CConnectionMock()
rtc = PCF8573Full(mock)
pin = FakePin()
seen = []
rtc.on_interrupt(seen.append, int_pin=pin)
check_true('on_interrupt_rising', pin.edge == InputPin.RISING)
mock.set_register(0x10, 0x02)
pin.handler()
check_true('on_interrupt_callback', seen == [0x02])
check_true('on_interrupt_clears', mock.writes[-1] == bytes([0x60]))
mock.set_register(0x10, 0x00)
pin.handler()
check_true('on_interrupt_no_spurious', seen == [0x02])
rtc.off_interrupt()
check_true('off_interrupt', pin.handler is None)

print('===DONE: %d passed, %d failed===' % (passed, failed))
