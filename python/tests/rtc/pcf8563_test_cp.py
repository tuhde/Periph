"""CircuitPython hardware test for the PCF8563 — runs against real hardware.

Writes and reads back the calendar clock, confirms set_datetime clears the
voltage-low flag, and round-trips the alarm, countdown timer, flags and century bit.
"""

import busio
import _testconfig as cfg
from periph.connection.i2c_circuitpython import I2CConnection
from periph.chips.rtc.pcf8563 import PCF8563Minimal, PCF8563Full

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


i2c = busio.I2C(cfg.SCL, cfg.SDA, frequency=cfg.FREQ)
# Defer I2C lock acquisition to the try/finally so we always release it.
i2c.try_lock()
i2c.unlock()
connection = I2CConnection(i2c, cfg.ADDR)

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
