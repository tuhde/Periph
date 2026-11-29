"""Unit test for the DS1307 — runs without hardware using the I2C mock.

Verifies the read-only init, BCD / 12-hour conversion, the one-transaction
set_datetime with CH cleared and 24-hour mode, range validation, the CH
read-modify-writes, partial time/date access, the 12/24-hour switch, the
square-wave / static output bits and the RAM range checks, by observing
what the driver writes to the mock.
"""

from periph.connection.i2c_mock import I2CConnectionMock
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


def raises(fn):
    try:
        fn()
    except ValueError:
        return True
    return False


def data_writes(mock):
    # Register writes carry the register byte plus at least one data byte.
    return [w for w in mock.writes if len(w) >= 2]


# init: reads SECONDS once, writes nothing.
mock = I2CConnectionMock()
DS1307Minimal(mock)
check_true('init_reads_seconds', mock.writes == [bytes([0x00])])
check_true('init_no_write', not data_writes(mock))

# get_datetime: 2026-11-29 Sunday 14:30:45, 24-hour mode, CH set (masked off).
mock = I2CConnectionMock()
mock.set_register(0x00, 0xC5, 0x30, 0x14, 0x07, 0x29, 0x11, 0x26)
rtc = DS1307Minimal(mock)
check_true('get_datetime', rtc.get_datetime() == (2026, 11, 29, 7, 14, 30, 45))
# 12-hour mode: 02 PM -> 14, 12 AM -> 0, 12 PM -> 12, 11 AM -> 11.
mock.set_register(0x02, 0x62)
check_true('get_datetime_12h_pm', rtc.get_datetime()[4] == 14)
mock.set_register(0x02, 0x52)
check_true('get_datetime_12am', rtc.get_datetime()[4] == 0)
mock.set_register(0x02, 0x72)
check_true('get_datetime_12pm', rtc.get_datetime()[4] == 12)
mock.set_register(0x02, 0x51)
check_true('get_datetime_11am', rtc.get_datetime()[4] == 11)
# 24-hour mode with the 20-hour bit: 23.
mock.set_register(0x02, 0x23)
check_true('get_datetime_23h', rtc.get_datetime()[4] == 23)

# set_datetime: one 7-byte write at 0x00, CH = 0, 24-hour mode, weekday as is.
mock = I2CConnectionMock()
mock.set_register(0x00, 0x80, 0x00, 0x40)
rtc = DS1307Minimal(mock)
mock.writes.clear()
rtc.set_datetime(2026, 11, 29, 7, 23, 59, 58)
check_true('set_datetime_one_write', data_writes(mock) == [bytes([0x00, 0x58, 0x59, 0x23, 0x07, 0x29, 0x11, 0x26])])
check_true('set_datetime_rejects_2100', raises(lambda: rtc.set_datetime(2100, 1, 1, 5, 0, 0, 0)))
check_true('set_datetime_rejects_1999', raises(lambda: rtc.set_datetime(1999, 1, 1, 5, 0, 0, 0)))
check_true('set_datetime_rejects_weekday_0', raises(lambda: rtc.set_datetime(2026, 1, 1, 0, 0, 0, 0)))
check_true('set_datetime_rejects_weekday_8', raises(lambda: rtc.set_datetime(2026, 1, 1, 8, 0, 0, 0)))
check_true('set_datetime_rejects_month', raises(lambda: rtc.set_datetime(2026, 13, 1, 1, 0, 0, 0)))
check_true('set_datetime_rejects_day', raises(lambda: rtc.set_datetime(2026, 1, 32, 1, 0, 0, 0)))
check_true('set_datetime_rejects_hour', raises(lambda: rtc.set_datetime(2026, 1, 1, 1, 24, 0, 0)))
check_true('set_datetime_rejects_minute', raises(lambda: rtc.set_datetime(2026, 1, 1, 1, 0, 60, 0)))
check_true('set_datetime_rejects_second', raises(lambda: rtc.set_datetime(2026, 1, 1, 1, 0, 0, 60)))
mock.writes.clear()
raises(lambda: rtc.set_datetime(2026, 1, 1, 1, 0, 0, 60))
check_true('set_datetime_rejected_no_write', not data_writes(mock))

# CH: halt / start keep the seconds; is_running / valid follow CH.
mock = I2CConnectionMock()
mock.set_register(0x00, 0x42)
rtc = DS1307Full(mock)
check_true('is_running_true', rtc.is_running() and rtc.valid())
rtc.halt()
check_true('halt', mock.registers[0x00] == 0xC2)
check_true('is_running_false', not rtc.is_running() and not rtc.valid())
rtc.start()
check_true('start', mock.registers[0x00] == 0x42)

# Partial reads.
mock = I2CConnectionMock()
mock.set_register(0x00, 0x05, 0x07, 0x69, 0x03, 0x31, 0x12, 0x99)
rtc = DS1307Full(mock)
check_true('get_time_12h', rtc.get_time() == (21, 7, 5))
check_true('get_date', rtc.get_date() == (2099, 12, 31, 3))

# set_time keeps CH and the 12-hour mode; one 3-byte write.
mock = I2CConnectionMock()
mock.set_register(0x00, 0x80, 0x00, 0x40)
rtc = DS1307Full(mock)
mock.writes.clear()
rtc.set_time(13, 45, 30)
check_true('set_time_keeps_ch_12h', data_writes(mock) == [bytes([0x00, 0xB0, 0x45, 0x61])])
mock.set_register(0x00, 0x00, 0x00, 0x00)
mock.writes.clear()
rtc.set_time(0, 0, 9)
check_true('set_time_24h', data_writes(mock) == [bytes([0x00, 0x09, 0x00, 0x00])])
check_true('set_time_rejects', raises(lambda: rtc.set_time(24, 0, 0)))

# set_date: one 4-byte write at 0x03.
mock.writes.clear()
rtc.set_date(2024, 2, 29, 4)
check_true('set_date', data_writes(mock) == [bytes([0x03, 0x04, 0x29, 0x02, 0x24])])
check_true('set_date_rejects', raises(lambda: rtc.set_date(2026, 0, 1, 1)))

# 12/24-hour switch re-enters the hour.
mock = I2CConnectionMock()
mock.set_register(0x02, 0x00)
rtc = DS1307Full(mock)
rtc.set_hour_mode(True)
check_true('hour_mode_midnight_12h', mock.registers[0x02] == 0x52)
mock.set_register(0x02, 0x12)
rtc.set_hour_mode(True)
check_true('hour_mode_noon_12h', mock.registers[0x02] == 0x72)
mock.set_register(0x02, 0x23)
rtc.set_hour_mode(True)
check_true('hour_mode_23_12h', mock.registers[0x02] == 0x71)
rtc.set_hour_mode(False)
check_true('hour_mode_back_24h', mock.registers[0x02] == 0x23)

# CONTROL: square wave keeps OUT, set_output clears SQWE and keeps RS.
mock = I2CConnectionMock()
mock.set_register(0x07, 0x83)
rtc = DS1307Full(mock)
rtc.set_square_wave(1)
check_true('square_wave_1hz', mock.registers[0x07] == 0x90)
rtc.set_square_wave(4096)
check_true('square_wave_4096', mock.registers[0x07] == 0x91)
rtc.set_square_wave(8192)
check_true('square_wave_8192', mock.registers[0x07] == 0x92)
rtc.set_square_wave(32768)
check_true('square_wave_32768', mock.registers[0x07] == 0x93)
rtc.set_square_wave(None)
check_true('square_wave_off', mock.registers[0x07] == 0x83)
check_true('square_wave_rejects', raises(lambda: rtc.set_square_wave(512)))
rtc.set_square_wave(1)
rtc.set_output(False)
check_true('output_low', mock.registers[0x07] == 0x00)
rtc.set_output(True)
check_true('output_high', mock.registers[0x07] == 0x80 and rtc.get_control() == 0x80)

# RAM: offset 0x08, range checks, no wrap.
mock = I2CConnectionMock()
rtc = DS1307Full(mock)
mock.writes.clear()
rtc.write_ram(0, b'Hi')
check_true('write_ram', data_writes(mock) == [bytes([0x08, 0x48, 0x69])])
check_true('read_ram', rtc.read_ram(0, 2) == b'Hi')
rtc.write_ram(55, b'\xA5')
check_true('write_ram_last', mock.registers[0x3F] == 0xA5 and rtc.read_ram(55, 1) == b'\xA5')
check_true('ram_rejects_address', raises(lambda: rtc.read_ram(56, 1)))
check_true('ram_rejects_wrap', raises(lambda: rtc.read_ram(50, 7)) and raises(lambda: rtc.write_ram(55, b'ab')))
check_true('ram_rejects_empty', raises(lambda: rtc.read_ram(0, 0)) and raises(lambda: rtc.write_ram(0, b'')))

print('===DONE: %d passed, %d failed===' % (passed, failed))
