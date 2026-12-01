"""Linux hardware test for the PCF8563 — runs against a Raspberry Pi.

Writes and reads back the calendar clock, confirms set_datetime clears the
voltage-low flag, and round-trips the alarm, countdown timer, flags and century bit.
"""

import os
from periph.connection.i2c_linux import I2CConnection
from periph.chips.rtc.pcf8563 import PCF8563Minimal, PCF8563Full, I2C_ADDRESS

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


I2C_BUS = int(os.environ.get('LINUX_I2C_BUS', '1'))
I2C_ADDR = int(os.environ.get('I2C_ADDR', hex(I2C_ADDRESS)), 16)

connection = I2CConnection(I2C_BUS, I2C_ADDR)

rtc = PCF8563Minimal(connection)
check_true('construct_minimal', isinstance(rtc, PCF8563Minimal))

rtc.set_datetime(2026, 9, 23, 3, 12, 0, 0)
year, month, day, weekday, hour, minute, second = rtc.get_datetime()
check_true('datetime_roundtrip_date', (year, month, day, weekday) == (2026, 9, 23, 3))
check_true('datetime_roundtrip_time', (hour, minute) == (12, 0))

rtc_full = PCF8563Full(connection)
check_true('clock_valid_after_set_datetime', rtc_full.clock_valid())

rtc_full.set_alarm(minute=15, hour=6)
check_true('alarm_roundtrip', rtc_full.get_alarm() == (15, 6, None, None))
rtc_full.disable_alarm()
check_true('alarm_disabled', rtc_full.get_alarm() == (None, None, None, None))
rtc_full.clear_alarm_flag()
check_true('alarm_flag_clear', not rtc_full.alarm_flag())

rtc_full.configure_timer(30, '1hz')
check_true('timer_running', 0 < rtc_full.read_timer() <= 30)
rtc_full.disable_timer()
rtc_full.clear_timer_flag()
check_true('timer_flag_clear', not rtc_full.timer_flag())

rtc_full.set_century(1)
check_true('century_keeps_month', rtc_full.get_datetime()[1] == 9)
rtc_full.set_century(0)
rtc_full.set_clock_output(None)

print('===DONE: %d passed, %d failed===' % (passed, failed))
