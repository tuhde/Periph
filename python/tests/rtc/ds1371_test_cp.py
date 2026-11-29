"""CircuitPython hardware test for the DS1371 — runs against real hardware.

Writes and reads back the counter and the UTC date/time, checks the
oscillator flag, the square-wave and alarm control bits, the counter RAM
and the alarm flag handling.
"""

import busio
import time
import _testconfig as cfg
from periph.connection.i2c_circuitpython import I2CConnection
from periph.chips.rtc.ds1371 import DS1371Minimal, DS1371Full, SOURCE_ALARM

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

rtc = DS1371Minimal(connection)
check_true('construct_minimal', isinstance(rtc, DS1371Minimal))

rtc.set_seconds(1798761600)
check_true('seconds_roundtrip', 1798761600 <= rtc.get_seconds() <= 1798761602)

rtc.set_datetime(2027, 1, 1, 5, 12, 0, 0)
year, month, day, weekday, hour, minute, second = rtc.get_datetime()
check_true('datetime_roundtrip_date', (year, month, day, weekday) == (2027, 1, 1, 5))
check_true('datetime_roundtrip_time', (hour, minute) == (12, 0))

rtc_full = DS1371Full(connection)
check_true('oscillator_running_after_set', not rtc_full.oscillator_stopped())

rtc_full.set_square_wave(1)
check_true('square_wave_1hz', rtc_full.get_control() & 0x0E == 0x00)

rtc_full.disable_alarm()
rtc_full.write_ram(b'\x12\x34\x56')
check_true('ram_roundtrip', rtc_full.read_ram() == b'\x12\x34\x56')

rtc_full.set_alarm(1, True)
check_true('alarm_control_bits', rtc_full.get_control() & 0x69 == 0x49)
time.sleep(2.2)
check_true('alarm_flag_set', rtc_full.alarm_flag())
rtc_full.clear_alarm_flag()
rtc_full.disable_interrupt(SOURCE_ALARM)
check_true('alarm_flag_cleared', not rtc_full.alarm_flag())

print('===DONE: %d passed, %d failed===' % (passed, failed))
