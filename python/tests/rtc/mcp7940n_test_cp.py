"""CircuitPython hardware test for the MCP7940N — runs against real hardware.

Writes and reads back the date/time, checks that the oscillator runs, the
battery enable, the leap-year flag, the SRAM, an alarm round trip, the
once-per-second alarm flag and the trim round trip.
"""

import busio
import time
import _testconfig as cfg
from periph.connection.i2c_circuitpython import I2CConnection
from periph.chips.rtc.mcp7940n import MCP7940NMinimal, MCP7940NFull, SOURCE_ALARM1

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

rtc = MCP7940NMinimal(connection)
check_true('construct_minimal', isinstance(rtc, MCP7940NMinimal))

rtc.set_datetime(2027, 1, 1, 5, 12, 0, 0)
time.sleep(1.2)
year, month, day, weekday, hour, minute, second = rtc.get_datetime()
check_true('datetime_roundtrip_date', (year, month, day, weekday) == (2027, 1, 1, 5))
check_true('datetime_roundtrip_time', (hour, minute) == (12, 0) and 1 <= second <= 3)

rtc_full = MCP7940NFull(connection)
check_true('oscillator_running', rtc_full.oscillator_running())
rtc_full.enable_battery(True)
check_true('battery_keeps_weekday', rtc_full.get_datetime()[3] == 5)

rtc.set_datetime(2028, 2, 29, 2, 23, 59, 59)
check_true('leap_year', rtc_full.is_leap_year())

rtc_full.write_sram(0, b'\x12\x34\x56')
rtc_full.write_sram(60, b'\xCA\xFE\x42\x99')
check_true('sram_roundtrip', rtc_full.read_sram(0, 3) == b'\x12\x34\x56'
           and rtc_full.read_sram(60, 4) == b'\xCA\xFE\x42\x99')

rtc_full.set_alarm(0, minute=30, hour=6, weekday=3, second=0, date=15, month=7)
a = rtc_full.get_alarm(0)
check_true('alarm_roundtrip', (a['second'], a['minute'], a['hour'], a['weekday'], a['date'],
                                a['month'], a['match'], a['enabled']) == (0, 30, 6, 3, 15, 7, 'all', True))
rtc_full.disable_alarm(0)

now = rtc_full.get_datetime()
rtc_full.set_alarm(1, second=(now[6] + 1) % 60, match='seconds')
time.sleep(1.5)
check_true('alarm_flag_set', rtc_full.poll_interrupt() & SOURCE_ALARM1)
check_true('alarm_flag_cleared', not rtc_full.alarm_flag(1))
rtc_full.disable_alarm(1)

rtc_full.set_trim(10.0)
check_true('trim_roundtrip', abs(rtc_full.get_trim() - 10.17) < 0.1)
rtc_full.set_trim(0)

print('===DONE: %d passed, %d failed===' % (passed, failed))
