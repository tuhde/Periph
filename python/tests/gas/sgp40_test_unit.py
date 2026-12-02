import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.gas.sgp40 as sgp40
from periph.chips.gas.sgp40 import SGP40Minimal, SGP40Full, SGP40Error, GasIndexAlgorithm, crc8

waits = []
sgp40._delay_ms = lambda ms: waits.append(ms)    # no real waits; record them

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
DEFAULT_COMP = bytes([0x80, 0x00, 0xA2, 0x66, 0x66, 0x93])

check_true('crc8_beef', crc8(b'\xBE\xEF') == 0x92)
check_true('crc8_default_rh', crc8(b'\x80\x00') == 0xA2)
check_true('crc8_default_t', crc8(b'\x66\x66') == 0x93)
check_true('crc8_min', crc8(b'\x00\x00') == 0x81)
check_true('crc8_max', crc8(b'\xFF\xFF') == 0xAC)

# init: serial number only, no measurement started
conn = I2CConnectionMock()
conn.queue_read(SERIAL)
waits.clear()
m = SGP40Minimal(conn)
check_true('init_sequence', conn.writes == [cmd(0x3682)])

# read: 0x260F + default compensation, 30 ms, one word
conn.writes.clear()
waits.clear()
conn.queue_read(word(30000))
r = m.read()
check_true('read_command', conn.writes == [bytes([0x26, 0x0F]) + DEFAULT_COMP] and waits == [30])
check_true('read_values', r == {'voc_raw': 30000, 'voc_index': 0})
bad = bytearray(word(30000))
bad[2] ^= 0xFF
conn.queue_read(bytes(bad))
check_raises('read_crc_error', SGP40Error, m.read)
conn.queue_read(word(30000)[:2])
check_raises('read_short', SGP40Error, m.read)

# blackout: first 46 samples report 0, then the index becomes non-zero
a = GasIndexAlgorithm()
outs = [a.process(30000) for _ in range(46)]
check_true('blackout', all(o == 0 for o in outs))
later = [a.process(30000) for _ in range(300)]
check_true('index_range', all(1 <= o <= 500 for o in later))
check_true('index_after_blackout', later[-1] >= 1)
a2 = GasIndexAlgorithm()
for _ in range(1500):
    a2.process(30000)
steady = a2.process(30000)
check_true('index_steady_state', 50 <= steady <= 150)
for _ in range(120):
    drop = a2.process(25000)
check_true('index_rises_on_voc_event', drop > steady)
a2.reset()
check_true('algorithm_reset', a2.process(30000) == 0)

# Full
conn = I2CConnectionMock()
conn.queue_read(SERIAL)
s = SGP40Full(conn)

conn.writes.clear()
waits.clear()
conn.queue_read(word(31000))
check_true('read_raw_default', s.read_raw() == 31000)
check_true('read_raw_default_cmd', conn.writes == [bytes([0x26, 0x0F]) + DEFAULT_COMP] and waits == [30])

# 50 %RH -> 0x8000, 25 C -> 0x6666; 100 %RH -> 0xFFFF, 130 C -> 0xFFFF; 0 %RH, -45 C -> 0x0000
conn.writes.clear()
conn.queue_read(word(31000))
s.read_raw(50.0, 25.0)
check_true('compensation_default_values', conn.writes == [bytes([0x26, 0x0F]) + DEFAULT_COMP])
conn.queue_read(word(31000))
s.read_raw(100.0, 130.0)
check_true('compensation_max', conn.writes[-1] == cmd(0x260F, 0xFFFF, 0xFFFF))
conn.queue_read(word(31000))
s.read_raw(0.0, -45.0)
check_true('compensation_min', conn.writes[-1] == cmd(0x260F, 0x0000, 0x0000))
conn.queue_read(word(31000))
s.read_raw(150.0, 200.0)
check_true('compensation_clamped', conn.writes[-1] == cmd(0x260F, 0xFFFF, 0xFFFF))
conn.queue_read(word(31000))
s.read_raw(45.0, 22.5)
check_true('compensation_live', conn.writes[-1] == cmd(0x260F, int(45.0 * 65535 / 100 + 0.5),
                                                       int((22.5 + 45) * 65535 / 175 + 0.5)))
check_raises('read_raw_one_arg', ValueError, s.read_raw, 50.0, None)
check_raises('read_raw_one_arg_t', ValueError, s.read_raw, None, 25.0)
check_raises('set_compensation_one_arg', ValueError, s.set_compensation, 50.0, None)

# stored compensation is used by read/read_raw/read_voc_index
s.set_compensation(45.0, 22.5)
live = cmd(0x260F, int(45.0 * 65535 / 100 + 0.5), int((22.5 + 45) * 65535 / 175 + 0.5))
conn.writes.clear()
conn.queue_read(word(31000))
s.read_raw()
conn.queue_read(word(31000))
s.read()
conn.queue_read(word(31000))
s.read_voc_index()
check_true('stored_compensation', conn.writes == [live, live, live])
s.set_compensation(None, None)
conn.writes.clear()
conn.queue_read(word(31000))
s.read_raw()
check_true('default_compensation_restored', conn.writes == [bytes([0x26, 0x0F]) + DEFAULT_COMP])

# read_voc_index advances the algorithm once per call; reset restarts the blackout
s.reset_algorithm()
for _ in range(46):
    conn.queue_read(word(30000))
    check_true('voc_index_blackout', s.read_voc_index() == 0)
conn.queue_read(word(30000))
check_true('voc_index_after_blackout', 1 <= s.read_voc_index() <= 500)
s.reset_algorithm()
conn.queue_read(word(30000))
check_true('reset_restarts_blackout', s.read_voc_index() == 0)

conn.writes.clear()
waits.clear()
conn.queue_read(word(0xD400))
check_true('self_test_passed', s.self_test())
check_true('self_test_command', conn.writes == [cmd(0x280E)] and waits == [320])
conn.queue_read(word(0x4B00))
check_true('self_test_failed', not s.self_test())
conn.queue_read(word(0xD4FF))
check_true('self_test_ignores_second_byte', s.self_test())

conn.writes.clear()
s.heater_off()
check_true('heater_off', conn.writes == [cmd(0x3615)])

conn.queue_read(word(0x0000) + word(0x0123) + word(0x4567))
check_true('serial_number', s.serial_number() == 0x000001234567)
conn.queue_read(word(0xFFFF) + word(0xFFFF) + word(0xFFFF))
check_true('serial_number_48bit', s.serial_number() == (1 << 48) - 1)

gc = I2CConnectionMock()
conn.writes.clear()
s.soft_reset(gc)
check_true('soft_reset_general_call', gc.writes == [bytes([0x06])] and conn.writes == [])
check_raises('soft_reset_needs_connection', SGP40Error, s.soft_reset, None)

conn.writes.clear()
conn.queue_read(word(0xBEEF))
check_true('read_word', s.read_word(0x3682) == 0xBEEF and conn.writes == [cmd(0x3682)])
check_raises('read_word_range', ValueError, s.read_word, 0x10000)
s.write_command(0x260F, bytes([0xBE, 0xEF]))
check_true('write_command_crc', conn.writes[-1] == bytes([0x26, 0x0F, 0xBE, 0xEF, 0x92]))
s.write_command(0x3615)
check_true('write_command_no_data', conn.writes[-1] == bytes([0x36, 0x15]))
check_raises('write_command_odd', ValueError, s.write_command, 0x260F, b'\x01')

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
