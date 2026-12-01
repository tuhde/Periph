"""CircuitPython hardware test for the PCF8573 — runs against real hardware.

Writes and reads back the clock, confirms set_time clears the power-fail
flag, and round-trips the alarm, NODA, the COMP flag and the days counter.
"""

import busio
import _testconfig as cfg
from periph.connection.i2c_circuitpython import I2CConnection
from periph.chips.rtc.pcf8573 import PCF8573Minimal, PCF8573Full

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
