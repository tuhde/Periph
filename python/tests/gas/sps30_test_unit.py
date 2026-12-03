import struct
import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.gas.sps30 as sps30
from periph.chips.gas.sps30 import SPS30Minimal, SPS30Full, SPS30Error, crc8

waits = []
sps30._delay_ms = lambda ms: waits.append(ms)    # no real waits; record them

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


def words(data):
    """Split data into 2-byte words and append a CRC to each."""
    out = b''
    for i in range(0, len(data), 2):
        out += data[i:i + 2] + bytes([crc8(data[i:i + 2])])
    return out


def ptr(p, data=b''):
    return bytes([p >> 8, p & 0xFF]) + words(data)


def string_response(text):
    raw = text.encode('ascii')
    raw = raw + bytes(32 - len(raw))
    return words(raw)


VALUES = (1.5, 2.25, 3.0, 4.75, 10.0, 12.5, 13.0, 13.5, 14.0, 0.5)
MEASURED = words(struct.pack('>10f', *VALUES))
READY = words(b'\x00\x01')
NOT_READY = words(b'\x00\x00')
START = bytes([0x00, 0x10, 0x03, 0x00, 0xAC])

check_true('crc8_beef', crc8(b'\xBE\xEF') == 0x92)
check_true('crc8_start_argument', crc8(b'\x03\x00') == 0xAC)
check_true('crc8_min', crc8(b'\x00\x00') == 0x81)

# init: article code, then start measurement
conn = I2CConnectionMock()
conn.queue_read(string_response('00080000'))
waits.clear()
m = SPS30Minimal(conn)
check_true('init_sequence', conn.writes == [ptr(0xD025), START] and waits == [20])

bad = bytearray(string_response('00080000'))
bad[2] ^= 0xFF
c2 = I2CConnectionMock()
c2.queue_read(bytes(bad))
check_raises('init_crc_error', SPS30Error, SPS30Minimal, c2)

# read: data-ready poll, then 0x0300
conn.writes.clear()
waits.clear()
conn.queue_read(READY)
conn.queue_read(MEASURED)
r = m.read()
check_true('read_commands', conn.writes == [ptr(0x0202), ptr(0x0300)] and waits == [])
check_true('read_values', r == {'pm1_0': 1.5, 'pm2_5': 2.25, 'pm4_0': 3.0, 'pm10': 4.75})

conn.writes.clear()
waits.clear()
conn.queue_read(NOT_READY)
conn.queue_read(NOT_READY)
conn.queue_read(READY)
conn.queue_read(MEASURED)
m.read()
check_true('read_polls_100ms', conn.writes == [ptr(0x0202)] * 3 + [ptr(0x0300)] and waits == [100, 100])

waits.clear()
for _ in range(40):
    conn.queue_read(NOT_READY)
check_raises('read_timeout', SPS30Error, m.read)
check_true('read_timeout_4s', sum(waits) == 4000)

bad = bytearray(MEASURED)
bad[58] ^= 0x01
conn.queue_read(READY)
conn.queue_read(bytes(bad))
check_raises('read_crc_error', SPS30Error, m.read)
conn.queue_read(READY)
conn.queue_read(MEASURED[:30])
check_raises('read_short', SPS30Error, m.read)

# Full
conn = I2CConnectionMock()
conn.queue_read(string_response('00080000'))
s = SPS30Full(conn)

conn.queue_read(READY)
conn.queue_read(MEASURED)
a = s.read_all()
check_true('read_all', a == {'pm1_0': 1.5, 'pm2_5': 2.25, 'pm4_0': 3.0, 'pm10': 4.75, 'nc0_5': 10.0,
                             'nc1_0': 12.5, 'nc2_5': 13.0, 'nc4_0': 13.5, 'nc10': 14.0,
                             'typical_size_um': 0.5})
conn.queue_read(READY)
conn.queue_read(MEASURED)
check_true('read_number_concentration', s.read_number_concentration() == {
    'nc0_5': 10.0, 'nc1_0': 12.5, 'nc2_5': 13.0, 'nc4_0': 13.5, 'nc10': 14.0})

conn.writes.clear()
conn.queue_read(READY)
check_true('data_ready_true', s.data_ready() and conn.writes == [ptr(0x0202)])
conn.queue_read(NOT_READY)
check_true('data_ready_false', not s.data_ready())
conn.queue_read(words(b'\x01\x00'))
check_true('data_ready_byte1_only', not s.data_ready())

conn.writes.clear()
waits.clear()
s.stop()
s.start()
check_true('stop_start', conn.writes == [ptr(0x0104), START] and waits == [20, 20])

conn.writes.clear()
s.set_cleaning_interval(345600)
check_true('set_cleaning_interval', conn.writes == [ptr(0x8004, bytes([0x00, 0x05, 0x46, 0x00]))])
s.set_cleaning_interval(0)
check_true('set_cleaning_interval_disable', conn.writes[-1] == ptr(0x8004, bytes(4)))
check_raises('set_cleaning_interval_range', ValueError, s.set_cleaning_interval, 1 << 32)
check_raises('set_cleaning_interval_negative', ValueError, s.set_cleaning_interval, -1)

conn.writes.clear()
conn.queue_read(words(bytes([0x00, 0x09, 0x3A, 0x80])))
check_true('get_cleaning_interval', s.get_cleaning_interval() == 604800 and conn.writes == [ptr(0x8004)])
conn.queue_read(words(b'\xFF\xFF\xFF\xFF'))
check_true('get_cleaning_interval_32bit', s.get_cleaning_interval() == 0xFFFFFFFF)

conn.writes.clear()
waits.clear()
s.start_fan_cleaning()
check_true('start_fan_cleaning', conn.writes == [ptr(0x5607)] and waits == [10000])

conn.writes.clear()
conn.queue_read(string_response('00080000'))
check_true('article_code', s.article_code() == '00080000' and conn.writes == [ptr(0xD025)])
conn.writes.clear()
conn.queue_read(string_response('AB12CD34EF56GH78'))
check_true('serial_number', s.serial_number() == 'AB12CD34EF56GH78' and conn.writes == [ptr(0xD033)])
conn.queue_read(words(b'X' * 32))
check_true('serial_number_32_chars', s.serial_number() == 'X' * 32)

conn.writes.clear()
waits.clear()
s.reset()
check_true('reset', conn.writes == [ptr(0xD304)] and waits == [100])

conn.writes.clear()
conn.queue_read(words(b'\xBE\xEF'))
check_true('read_word', s.read_word(0x0202) == b'\xBE\xEF' and conn.writes == [ptr(0x0202)])
check_raises('read_word_range', ValueError, s.read_word, 0x10000)
conn.queue_read(b'\xBE\xEF\x00')
check_raises('read_word_crc', SPS30Error, s.read_word, 0x0202)
s.write_command(0x0010, bytes([0x03, 0x00]))
check_true('write_command_crc', conn.writes[-1] == START)
s.write_command(0x0104)
check_true('write_command_no_data', conn.writes[-1] == bytes([0x01, 0x04]))
check_raises('write_command_odd', ValueError, s.write_command, 0x0010, b'\x03')
check_raises('write_command_range', ValueError, s.write_command, -1)

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
