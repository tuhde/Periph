"""Unit test for the PCF8563 — runs without hardware using the I2C mock.

Verifies BCD conversion, the single-burst time access, VL/century handling,
active-low alarm enables, timer and CLKOUT encoding, the write-0-to-clear
AF/TF semantics and the interrupt enables by observing what the driver
writes to the mock.
"""

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.rtc.pcf8563 import (
    PCF8563Minimal, PCF8563Full, SOURCE_ALARM, SOURCE_TIMER,
)

passed = 0
failed = 0

R = PCF8563Full


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


def last_write(mock, reg):
    return [w[1] for w in mock.writes if len(w) == 2 and w[0] == reg][-1]


def expect_value_error(label, fn):
    try:
        fn()
        check_true(label, False)
    except ValueError:
        check_true(label, True)


# init: no writes at all.
mock = I2CConnectionMock()
PCF8563Minimal(mock)
check_true('init_no_writes', not [w for w in mock.writes if len(w) > 1])

# get_datetime: 2026-09-23 Wednesday(3) 14:30:45; VL and C are masked off.
mock = I2CConnectionMock()
mock.set_register(R._REG_VL_SECONDS, 0xC5, 0x30, 0x14, 0x23, 0x03, 0x89, 0x26)
rtc = PCF8563Minimal(mock)
dt = rtc.get_datetime()
check_true('get_datetime_time', dt[4:7] == (14, 30, 45))
check_true('get_datetime_date', dt[0:4] == (2026, 9, 23, 3))

# set_datetime: one 7-byte BCD burst at 0x02, VL = 0, C = 0, no STOP use.
mock = I2CConnectionMock()
rtc = PCF8563Minimal(mock)
rtc.set_datetime(2026, 12, 31, 4, 23, 59, 58)
data_writes = [w for w in mock.writes if len(w) > 1]
time_write = [w for w in data_writes if w[0] == R._REG_VL_SECONDS]
check_true('set_datetime_single_burst',
           len(data_writes) == 1 and len(time_write) == 1
           and time_write[0][1:] == bytes([0x58, 0x59, 0x23, 0x31, 0x04, 0x12, 0x26]))
expect_value_error('set_datetime_rejects_2100', lambda: rtc.set_datetime(2100, 1, 1, 5, 0, 0, 0))
expect_value_error('set_datetime_rejects_1999', lambda: rtc.set_datetime(1999, 1, 1, 5, 0, 0, 0))

# VL: clock_valid and clear_vl keep the seconds value.
mock = I2CConnectionMock()
rtc = PCF8563Full(mock)
mock.set_register(R._REG_VL_SECONDS, 0xD9)
check_true('clock_invalid', not rtc.clock_valid())
rtc.clear_vl()
check_true('clear_vl_keeps_seconds', mock.registers[R._REG_VL_SECONDS] == 0x59)
check_true('clock_valid', rtc.clock_valid())

# STOP: set/clear, TESTC preserved, TEST1 written 0.
mock = I2CConnectionMock()
rtc = PCF8563Full(mock)
mock.set_register(R._REG_CONTROL_STATUS_1, 0x88)  # TEST1, TESTC
rtc.stop()
check_true('stop', mock.registers[R._REG_CONTROL_STATUS_1] == 0x28)
rtc.start()
check_true('start', mock.registers[R._REG_CONTROL_STATUS_1] == 0x08)

# Alarm: None fields disabled (bit 7 set), values BCD with AE = 0; AF cleared, TF kept.
mock = I2CConnectionMock()
rtc = PCF8563Full(mock)
mock.set_register(R._REG_CONTROL_STATUS_2, 0x0E)  # AF, TF, AIE
rtc.set_alarm(minute=45, weekday=6)
check_true('set_alarm_registers',
           [mock.registers[r] for r in range(0x09, 0x0D)] == [0x45, 0x80, 0x80, 0x06])
check_true('get_alarm_roundtrip', rtc.get_alarm() == (45, None, None, 6))
check_true('set_alarm_clears_af_keeps_tf_aie', last_write(mock, R._REG_CONTROL_STATUS_2) == 0x06)
rtc.set_alarm(minute=0, hour=23, day=31)
check_true('get_alarm_full', rtc.get_alarm() == (0, 23, 31, None))
mock.set_register(R._REG_CONTROL_STATUS_2, 0x02)
rtc.disable_alarm()
check_true('disable_alarm_registers',
           [mock.registers[r] for r in range(0x09, 0x0D)] == [0x80] * 4)
check_true('disable_alarm_aie', last_write(mock, R._REG_CONTROL_STATUS_2) == 0x0C)
check_true('get_alarm_disabled', rtc.get_alarm() == (None, None, None, None))

# Timer: Timer_control, value, TI_TP, TE; disable -> TD = 11.
mock = I2CConnectionMock()
rtc = PCF8563Full(mock)
rtc.configure_timer(30, '1hz', pulsed=True)
check_true('timer_value', mock.registers[R._REG_TIMER] == 30)
check_true('timer_control', mock.registers[R._REG_TIMER_CONTROL] == 0x82)
check_true('timer_ti_tp', mock.registers[R._REG_CONTROL_STATUS_2] == 0x1C)
rtc.configure_timer(3, '1_60hz')
check_true('timer_control_1_60', mock.registers[R._REG_TIMER_CONTROL] == 0x83)
check_true('timer_level', mock.registers[R._REG_CONTROL_STATUS_2] == 0x0C)
rtc.configure_timer(255, '4096hz')
check_true('timer_control_4096', mock.registers[R._REG_TIMER_CONTROL] == 0x80)
rtc.disable_timer()
check_true('timer_disabled', mock.registers[R._REG_TIMER_CONTROL] == 0x03)
mock.registers[R._REG_TIMER] = 17
check_true('read_timer', rtc.read_timer() == 17)
expect_value_error('timer_rejects_0', lambda: rtc.configure_timer(0, '1hz'))
expect_value_error('timer_rejects_source', lambda: rtc.configure_timer(5, '2hz'))

# CLKOUT: FE + FD, None disables.
mock = I2CConnectionMock()
rtc = PCF8563Full(mock)
rtc.set_clock_output(1)
check_true('clkout_1hz', mock.registers[R._REG_CLKOUT_CONTROL] == 0x83)
rtc.set_clock_output(1024)
check_true('clkout_1024', mock.registers[R._REG_CLKOUT_CONTROL] == 0x81)
rtc.set_clock_output(32768)
check_true('clkout_32768', mock.registers[R._REG_CLKOUT_CONTROL] == 0x80)
rtc.set_clock_output(None)
check_true('clkout_off', mock.registers[R._REG_CLKOUT_CONTROL] == 0x00)
expect_value_error('clkout_rejects_2048', lambda: rtc.set_clock_output(2048))

# Century bit keeps the month.
mock = I2CConnectionMock()
rtc = PCF8563Full(mock)
mock.set_register(R._REG_CENTURY_MONTHS, 0x12)
rtc.set_century(1)
check_true('century_set', mock.registers[R._REG_CENTURY_MONTHS] == 0x92)
rtc.set_century(0)
check_true('century_clear', mock.registers[R._REG_CENTURY_MONTHS] == 0x12)

# Flags: read and clear; the other flag is written 1.
mock = I2CConnectionMock()
rtc = PCF8563Full(mock)
mock.set_register(R._REG_CONTROL_STATUS_2, 0x1F)
check_true('alarm_flag', rtc.alarm_flag())
check_true('timer_flag', rtc.timer_flag())
rtc.clear_alarm_flag()
check_true('clear_alarm_flag', last_write(mock, R._REG_CONTROL_STATUS_2) == 0x17)
mock.set_register(R._REG_CONTROL_STATUS_2, 0x1F)
rtc.clear_timer_flag()
check_true('clear_timer_flag', last_write(mock, R._REG_CONTROL_STATUS_2) == 0x1B)
mock.set_register(R._REG_CONTROL_STATUS_2, 0x00)
check_true('no_flags', not rtc.alarm_flag() and not rtc.timer_flag())

# poll_interrupt: returns AF/TF, clears only the flags seen set, keeps enables.
mock = I2CConnectionMock()
rtc = PCF8563Full(mock)
mock.set_register(R._REG_CONTROL_STATUS_2, 0x1B)  # TI_TP, AF, AIE, TIE
mock.writes.clear()
check_true('poll_interrupt_alarm', rtc.poll_interrupt() == SOURCE_ALARM)
check_true('poll_interrupt_write', last_write(mock, R._REG_CONTROL_STATUS_2) == 0x17)
mock.set_register(R._REG_CONTROL_STATUS_2, 0x0C)
check_true('poll_interrupt_both', rtc.poll_interrupt() == SOURCE_ALARM | SOURCE_TIMER)
check_true('poll_interrupt_clears_both', last_write(mock, R._REG_CONTROL_STATUS_2) == 0x00)
mock.set_register(R._REG_CONTROL_STATUS_2, 0x03)
mock.writes.clear()
check_true('poll_interrupt_none', rtc.poll_interrupt() == 0 and not [w for w in mock.writes if len(w) > 1])

# enable / disable interrupt: AIE / TIE, flags written 1.
mock = I2CConnectionMock()
rtc = PCF8563Full(mock)
rtc.enable_interrupt(SOURCE_ALARM | SOURCE_TIMER)
check_true('enable_interrupt', mock.registers[R._REG_CONTROL_STATUS_2] == 0x0F)
mock.set_register(R._REG_CONTROL_STATUS_2, 0x13)
rtc.disable_interrupt(SOURCE_ALARM)
check_true('disable_interrupt_alarm', mock.registers[R._REG_CONTROL_STATUS_2] == 0x1D)
rtc.disable_interrupt(SOURCE_TIMER)
check_true('disable_interrupt_timer', mock.registers[R._REG_CONTROL_STATUS_2] == 0x1C)

print('===DONE: %d passed, %d failed===' % (passed, failed))
if failed:
    raise SystemExit(1)
