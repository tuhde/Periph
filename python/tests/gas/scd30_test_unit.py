import struct
import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.gas.scd30 as scd30
from periph.chips.gas.scd30 import SCD30Full, SCD30Error, crc8

scd30._delay_ms = lambda ms: None          # no real waits in the unit test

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


def check_raises(label, exc, fn, *args):
    try:
        fn(*args)
        check_true(label, False)
    except exc:
        check_true(label, True)


def word(value):
    b = bytes([(value >> 8) & 0xFF, value & 0xFF])
    return b + bytes([crc8(b)])


def measurement(co2, t, rh):
    raw = struct.pack('>3f', co2, t, rh)
    out = b''
    for i in range(0, 12, 2):
        out += raw[i:i + 2] + bytes([crc8(raw[i:i + 2])])
    return out


def cmd(code, arg=None):
    b = bytes([code >> 8, code & 0xFF])
    if arg is not None:
        a = bytes([arg >> 8, arg & 0xFF])
        b += a + bytes([crc8(a)])
    return b


check_true('crc8_beef', crc8(b'\xBE\xEF') == 0x92)
check_true('crc8_zero', crc8(b'\x00\x00') == 0x81)

conn = I2CConnectionMock()
conn.queue_read(word(0x0342))          # firmware 3.66
conn.queue_read(word(2))               # interval
s = SCD30Full(conn)
check_true('init_sequence', conn.writes == [cmd(0xD100), cmd(0x4600), cmd(0x0010, 0)])

conn.writes.clear()
conn.queue_read(word(0))
conn.queue_read(word(1))
conn.queue_read(measurement(812.5, 23.25, 45.5))
r = s.read()
check_true('read_keys', sorted(r) == ['co2_ppm', 'humidity_rh', 'temperature_c'])
check_true('read_values', r['co2_ppm'] == 812.5 and r['temperature_c'] == 23.25 and r['humidity_rh'] == 45.5)
check_true('read_polls_until_ready', conn.writes == [cmd(0x0202), cmd(0x0202), cmd(0x0300)])

conn.queue_read(word(1))
conn.queue_read(measurement(400.0, 20.0, 50.0))
check_true('read_co2', s.read_co2() == 400.0)
conn.queue_read(word(1))
conn.queue_read(measurement(400.0, -5.5, 50.0))
check_true('read_temperature_negative', s.read_temperature() == -5.5)
conn.queue_read(word(1))
conn.queue_read(measurement(400.0, 20.0, 61.25))
check_true('read_humidity', s.read_humidity() == 61.25)

conn.queue_read(word(1))
check_true('data_ready_true', s.data_ready() is True)
conn.queue_read(word(0))
check_true('data_ready_false', s.data_ready() is False)
conn.writes.clear()
conn.queue_read(measurement(1000.0, 21.0, 40.0))
check_true('read_measurement', s.read_measurement() == (1000.0, 21.0, 40.0))
check_true('read_measurement_no_poll', conn.writes == [cmd(0x0300)])

bad = bytearray(measurement(1.0, 2.0, 3.0))
bad[17] ^= 0x01
conn.queue_read(bytes(bad))
check_raises('crc_error_raises', SCD30Error, s.read_measurement)
conn.queue_read(b'\x00\x01')
check_raises('short_read_raises', SCD30Error, s.read_word, 0x0202)

conn.writes.clear()
s.start(101325)
check_true('start_pressure_mbar', conn.writes[-1] == cmd(0x0010, 1013))
s.start(70049)
check_true('start_pressure_rounds_down', conn.writes[-1] == cmd(0x0010, 700))
s.start(70050)
check_true('start_pressure_rounds_up', conn.writes[-1] == cmd(0x0010, 701))
s.start()
check_true('start_no_pressure', conn.writes[-1] == cmd(0x0010, 0))
n = len(conn.writes)
check_raises('start_low_rejected', ValueError, s.start, 69999)
check_raises('start_high_rejected', ValueError, s.start, 140001)
check_true('start_rejected_no_traffic', len(conn.writes) == n)
s.stop()
check_true('stop', conn.writes[-1] == cmd(0x0104))

s.set_interval(5)
check_true('set_interval', conn.writes[-1] == cmd(0x4600, 5))
conn.queue_read(word(5))
check_true('get_interval', s.get_interval() == 5)
check_raises('interval_low_rejected', ValueError, s.set_interval, 1)
check_raises('interval_high_rejected', ValueError, s.set_interval, 1801)

s.set_auto_calibration(True)
check_true('set_asc_on', conn.writes[-1] == cmd(0x5306, 1))
s.set_auto_calibration(False)
check_true('set_asc_off', conn.writes[-1] == cmd(0x5306, 0))
conn.queue_read(word(1))
check_true('get_asc', s.get_auto_calibration() is True)

s.set_forced_calibration(420)
check_true('set_frc', conn.writes[-1] == cmd(0x5204, 420))
conn.queue_read(word(400))
check_true('get_frc', s.get_forced_calibration() == 400)
check_raises('frc_low_rejected', ValueError, s.set_forced_calibration, 399)
check_raises('frc_high_rejected', ValueError, s.set_forced_calibration, 2001)

s.set_temperature_offset(1.5)
check_true('set_offset', conn.writes[-1] == cmd(0x5403, 150))
s.set_temperature_offset(0.014)
check_true('set_offset_rounds', conn.writes[-1] == cmd(0x5403, 1))
conn.queue_read(word(275))
check_true('get_offset', abs(s.get_temperature_offset() - 2.75) < 1e-9)
check_raises('offset_negative_rejected', ValueError, s.set_temperature_offset, -0.5)
check_raises('offset_high_rejected', ValueError, s.set_temperature_offset, 655.36)

s.set_altitude(520)
check_true('set_altitude', conn.writes[-1] == cmd(0x5102, 520))
conn.queue_read(word(520))
check_true('get_altitude', s.get_altitude() == 520)
check_raises('altitude_rejected', ValueError, s.set_altitude, 65536)

conn.queue_read(word(0x0342))
check_true('firmware_version', s.firmware_version() == (3, 66))

conn.queue_read(word(0xBEEF))
check_true('read_word', s.read_word(0x1234) == 0xBEEF and conn.writes[-1] == cmd(0x1234))
s.write_word(0x5102, 0xBEEF)
check_true('write_word_crc', conn.writes[-1] == bytes([0x51, 0x02, 0xBE, 0xEF, 0x92]))
check_raises('write_word_rejected', ValueError, s.write_word, 0x10000, 0)
check_raises('read_word_rejected', ValueError, s.read_word, -1)

conn.writes.clear()
s.start(95000)
s.soft_reset()
check_true('soft_reset_restarts', conn.writes[-2:] == [cmd(0xD304), cmd(0x0010, 950)])
s.stop()
conn.writes.clear()
s.soft_reset()
check_true('soft_reset_stopped', conn.writes == [cmd(0xD304)])

# timeout: interval 2 s + 1 s margin with a fake clock
clock = [0]
scd30._ticks_ms = lambda: clock[0]


def tick(ms):
    clock[0] += ms


scd30._delay_ms = tick
s.set_interval(2)
for _ in range(40):
    conn.queue_read(word(0))
check_raises('read_timeout', SCD30Error, s.read)
check_true('read_timeout_after_3s', 3000 <= clock[0] < 3200)

# out-of-range stored interval falls back to 2 s
conn2 = I2CConnectionMock()
conn2.queue_read(word(0x0342))
conn2.queue_read(word(0))
s2 = SCD30Full(conn2)
check_true('bad_interval_fallback', s2._interval == 2)

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
