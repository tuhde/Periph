import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.gas.sgp30 as sgp30
from periph.chips.gas.sgp30 import SGP30Minimal, SGP30Full, SGP30Error, crc8, absolute_humidity

waits = []
sgp30._delay_ms = lambda ms: waits.append(ms)    # no real waits; record them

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


def cmd(code, *args):
    b = bytes([code >> 8, code & 0xFF])
    for a in args:
        p = bytes([a >> 8, a & 0xFF])
        b += p + bytes([crc8(p)])
    return b


SERIAL = word(0x0000) + word(0x0123) + word(0x4567)

check_true('crc8_beef', crc8(b'\xBE\xEF') == 0x92)

# init: serial ID (0.5 ms wait), then Init_air_quality (10 ms)
conn = I2CConnectionMock()
conn.queue_read(SERIAL)
waits.clear()
m = SGP30Minimal(conn)
check_true('init_sequence', conn.writes == [cmd(0x3682), cmd(0x2003)])
check_true('init_waits', waits == [1, 10])

# read: Measure_air_quality, 12 ms, two words
conn.writes.clear()
waits.clear()
conn.queue_read(word(400) + word(0))
r = m.read()
check_true('read_init_phase', r == {'co2eq_ppm': 400, 'tvoc_ppb': 0})
check_true('read_command', conn.writes == [cmd(0x2008)] and waits == [12])
conn.queue_read(word(812) + word(1234))
r = m.read()
check_true('read_values', r['co2eq_ppm'] == 812 and r['tvoc_ppb'] == 1234)

bad = bytearray(word(812) + word(1234))
bad[5] ^= 0xFF
conn.queue_read(bytes(bad))
check_raises('read_crc_error', SGP30Error, m.read)
conn.queue_read(word(812))
check_raises('read_short', SGP30Error, m.read)

# Full
conn = I2CConnectionMock()
conn.queue_read(SERIAL)
s = SGP30Full(conn)

conn.queue_read(word(60000) + word(5))
check_true('read_co2eq', s.read_co2eq() == 60000)
conn.queue_read(word(400) + word(60000))
check_true('read_tvoc', s.read_tvoc() == 60000)

conn.writes.clear()
waits.clear()
conn.queue_read(word(13600) + word(18200))
check_true('read_raw', s.read_raw() == (13600, 18200))
check_true('read_raw_command', conn.writes == [cmd(0x2050)] and waits == [25])

conn.writes.clear()
conn.queue_read(word(0x8A3C) + word(0x91B2))
check_true('get_baseline', s.get_baseline() == (0x8A3C, 0x91B2))
check_true('get_baseline_command', conn.writes == [cmd(0x2015)])

conn.writes.clear()
s.set_baseline(0x8A3C, 0x91B2)
check_true('set_baseline_order', conn.writes == [cmd(0x201E, 0x91B2, 0x8A3C)])
check_raises('set_baseline_range', ValueError, s.set_baseline, 0x10000, 0)

conn.writes.clear()
s.set_humidity(15.5)
check_true('set_humidity_example', conn.writes == [cmd(0x2061, 0x0F80)])
s.set_humidity(0)
check_true('set_humidity_off', conn.writes[-1] == cmd(0x2061, 0x0000))
s.set_humidity(11.57)
check_true('set_humidity_default', conn.writes[-1] == cmd(0x2061, 0x0B92))
s.set_humidity(255.996)
check_true('set_humidity_max', conn.writes[-1] == cmd(0x2061, 0xFFFF))
check_raises('set_humidity_too_high', ValueError, s.set_humidity, 256.0)
check_raises('set_humidity_negative', ValueError, s.set_humidity, -1.0)

ah = absolute_humidity(50.0, 25.0)
check_true('absolute_humidity', abs(ah - 11.5) < 0.1)
conn.writes.clear()
check_true('set_humidity_from_rh_returns', abs(s.set_humidity_from_rh(50.0, 25.0) - ah) < 1e-9)
check_true('set_humidity_from_rh_word', conn.writes == [cmd(0x2061, int(ah * 256 + 0.5))])

conn.writes.clear()
s.init_air_quality()
check_true('init_air_quality', conn.writes == [cmd(0x2003)])

conn.writes.clear()
waits.clear()
conn.queue_read(word(0xD400))
check_true('self_test_passed', s.self_test())
check_true('self_test_command', conn.writes == [cmd(0x2032)] and waits == [220])
conn.queue_read(word(0x0000))
check_true('self_test_failed', not s.self_test())

conn.queue_read(word(0x0020))
check_true('feature_set', s.feature_set() == 0x0020)
conn.queue_read(word(0x0000) + word(0x0123) + word(0x4567))
check_true('serial_id', s.serial_id() == 0x000001234567)
conn.queue_read(word(0xFFFF) + word(0xFFFF) + word(0xFFFF))
check_true('serial_id_48bit', s.serial_id() == (1 << 48) - 1)

gc = I2CConnectionMock()
conn.writes.clear()
s.soft_reset(gc)
check_true('soft_reset_general_call', gc.writes == [bytes([0x06])])
check_true('soft_reset_reinit', conn.writes == [cmd(0x2003)])
check_raises('soft_reset_needs_connection', SGP30Error, s.soft_reset, None)

conn.writes.clear()
conn.queue_read(word(0xBEEF))
check_true('read_word', s.read_word(0x202F) == 0xBEEF and conn.writes == [cmd(0x202F)])
check_raises('read_word_range', ValueError, s.read_word, 0x10000)
s.write_command(0x2061, bytes([0xBE, 0xEF]))
check_true('write_command_crc', conn.writes[-1] == bytes([0x20, 0x61, 0xBE, 0xEF, 0x92]))
s.write_command(0x2003)
check_true('write_command_no_data', conn.writes[-1] == bytes([0x20, 0x03]))
check_raises('write_command_odd', ValueError, s.write_command, 0x2061, b'\x01')

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
