"""CircuitPython hardware test for the MAX31341 — runs against real hardware.

Writes and reads back the date/time (including the century bit), checks
the revision, the oscillator flag, the RAM, an alarm round trip, the
once-per-second alarm flag and the countdown timer flag.
"""

import busio
import time
import _testconfig as cfg
from periph.connection.i2c_circuitpython import I2CConnection
from periph.chips.rtc.max31341 import MAX31341Minimal, MAX31341Full, SOURCE_TIMER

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

rtc = MAX31341Minimal(connection)
check_true('construct_minimal', isinstance(rtc, MAX31341Minimal))

rtc.set_datetime(2027, 1, 1, 5, 12, 0, 0)
time.sleep(1.2)
year, month, day, weekday, hour, minute, second = rtc.get_datetime()
check_true('datetime_roundtrip_date', (year, month, day, weekday) == (2027, 1, 1, 5))
check_true('datetime_roundtrip_time', (hour, minute) == (12, 0) and second <= 3)

rtc.set_datetime(2105, 2, 28, 4, 23, 59, 59)
time.sleep(1.2)
check_true('datetime_century', rtc.get_datetime()[:3] in ((2105, 2, 28), (2105, 3, 1)))

rtc_full = MAX31341Full(connection)
check_true('revision', rtc_full.revision() == 0x1)
rtc_full.clear_flags()
check_true('oscillator_running_after_set', not rtc_full.oscillator_stopped())

rtc_full.write_ram(0, b'\x12\x34\x56')
rtc_full.write_ram(60, b'\xCA\xFE\x42\x99')
check_true('ram_roundtrip', rtc_full.read_ram(0, 3) == b'\x12\x34\x56'
           and rtc_full.read_ram(60, 4) == b'\xCA\xFE\x42\x99')

rtc_full.set_alarm(2, minute=30, hour=6, day=3)
check_true('alarm_roundtrip', rtc_full.get_alarm(2) == {
    'second': None, 'minute': 30, 'hour': 6, 'day': 3, 'date': None})
rtc_full.disable_alarm(2)

rtc_full.set_alarm(1)                       # once per second
time.sleep(1.2)
check_true('alarm_flag_set', rtc_full.alarm_flag(1))
rtc_full.disable_alarm(1)

rtc_full.set_timer(16, 16)                  # 1 s
time.sleep(1.3)
check_true('timer_flag_set', rtc_full.clear_flags() & SOURCE_TIMER)
rtc_full.stop_timer()
check_true('timer_stopped', rtc_full.read_timer() in (0, 16))

print('===DONE: %d passed, %d failed===' % (passed, failed))
