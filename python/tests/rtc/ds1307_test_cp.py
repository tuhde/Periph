"""CircuitPython hardware test for the DS1307 — runs against real hardware.

Writes and reads back the calendar clock, confirms set_datetime starts the
oscillator, halts and restarts it, round-trips the partial time/date
writes, the 12/24-hour switch, the square-wave and static output bits and
the battery-backed RAM.
"""

import busio
import _testconfig as cfg
from periph.connection.i2c_circuitpython import I2CConnection
from periph.chips.rtc.ds1307 import DS1307Minimal, DS1307Full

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

rtc = DS1307Minimal(connection)
check_true('construct_minimal', isinstance(rtc, DS1307Minimal))

rtc.set_datetime(2026, 11, 29, 7, 12, 0, 0)
year, month, day, weekday, hour, minute, second = rtc.get_datetime()
check_true('datetime_roundtrip_date', (year, month, day, weekday) == (2026, 11, 29, 7))
check_true('datetime_roundtrip_time', (hour, minute) == (12, 0) and second <= 2)

rtc_full = DS1307Full(connection)
check_true('running_after_set_datetime', rtc_full.is_running() and rtc_full.valid())

rtc_full.halt()
check_true('halted', not rtc_full.is_running())
rtc_full.start()
check_true('restarted', rtc_full.is_running())

rtc_full.set_time(21, 15, 0)
hour, minute, second = rtc_full.get_time()
check_true('time_roundtrip', (hour, minute) == (21, 15) and second <= 2)
rtc_full.set_date(2024, 2, 29, 4)
check_true('date_roundtrip', rtc_full.get_date() == (2024, 2, 29, 4))

rtc_full.set_hour_mode(True)
check_true('hour_mode_12h_keeps_hour', rtc_full.get_time()[0] == 21)
rtc_full.set_hour_mode(False)
check_true('hour_mode_24h_keeps_hour', rtc_full.get_time()[0] == 21)

rtc_full.set_square_wave(1)
check_true('square_wave_1hz', (rtc_full.get_control() & 0x13) == 0x10)
rtc_full.set_output(True)
check_true('output_high', (rtc_full.get_control() & 0x90) == 0x80)
rtc_full.set_output(False)
check_true('output_low', (rtc_full.get_control() & 0x90) == 0x00)

rtc_full.write_ram(0, b'Periph')
check_true('ram_roundtrip', rtc_full.read_ram(0, 6) == b'Periph')
rtc_full.write_ram(55, b'\x5A')
check_true('ram_last_byte', rtc_full.read_ram(55, 1) == b'\x5A')

print('===DONE: %d passed, %d failed===' % (passed, failed))
