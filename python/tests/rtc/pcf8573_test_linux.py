"""Linux hardware test for the PCF8573 — runs against a Raspberry Pi.

Writes and reads back the clock, confirms set_time clears the power-fail
flag, and round-trips the alarm, NODA, the COMP flag and the days counter.
"""

import os
from periph.connection.i2c_linux import I2CConnection
from periph.chips.rtc.pcf8573 import PCF8573Minimal, PCF8573Full, I2C_ADDRESS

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

rtc = PCF8573Minimal(connection)
check_true('construct_minimal', isinstance(rtc, PCF8573Minimal))

rtc.set_time(9, 23, 12, 0)
check_true('time_roundtrip', rtc.get_time() == (9, 23, 12, 0))

rtc_full = PCF8573Full(connection)
check_true('power_failed_clear_after_set_time', not rtc_full.power_failed())

rtc_full.set_alarm(12, 31, 6, 15)
check_true('alarm_roundtrip', rtc_full.get_alarm() == (12, 31, 6, 15))
rtc_full.set_compare_date(False)
check_true('noda_set', rtc_full.read_flags()[0])
rtc_full.set_compare_date(True)
check_true('noda_reset', not rtc_full.read_flags()[0])
rtc_full.clear_alarm_flag()
check_true('alarm_flag_clear', not rtc_full.alarm_flag())

rtc_full.set_day(29)
check_true('set_day', rtc_full.get_time()[1] == 29)
rtc_full.clear_power_failed()
check_true('time_kept_after_clear_power_failed', rtc_full.get_time()[:2] == (9, 29))
rtc_full.reset_prescaler()

print('===DONE: %d passed, %d failed===' % (passed, failed))
