import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.gas.scd41 as scd41
from periph.chips.gas.scd41 import SCD41Full, SCD41Error, crc8

scd41._delay_ms = lambda ms: None          # no real waits in the unit test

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


def cmd(code, arg=None):
    b = bytes([code >> 8, code & 0xFF])
    if arg is not None:
        a = bytes([arg >> 8, arg & 0xFF])
        b += a + bytes([crc8(a)])
    return b


STOP = cmd(0x3F86)
START = cmd(0x21B1)
START_LP = cmd(0x21AC)

check_true('crc8_beef', crc8(b'\xBE\xEF') == 0x92)
check_true('crc8_offset_example', crc8(b'\x07\xE6') == 0x48)

conn = I2CConnectionMock()
conn.queue_read(word(0x1234) + word(0x5678) + word(0x9ABC))
s = SCD41Full(conn)
check_true('init_sequence', conn.writes == [STOP, cmd(0x3682), START])

conn.writes.clear()
conn.queue_read(word(0x0000))
conn.queue_read(word(0x8000))          # high bits only: not ready
conn.queue_read(word(0x8006))
conn.queue_read(bytes([0x01, 0xF4, 0x33, 0x66, 0x67, 0xA2, 0x5E, 0xB9, 0x3C]))
r = s.read()
check_true('read_keys', sorted(r) == ['co2_ppm', 'humidity_rh', 'temperature_c'])
check_true('read_values', r['co2_ppm'] == 500.0 and abs(r['temperature_c'] - 25.0) < 0.01
           and abs(r['humidity_rh'] - 37.0) < 0.01)
check_true('read_polls_until_ready', conn.writes == [cmd(0xE4B8)] * 3 + [cmd(0xEC05)])


def sample(co2, t_word, rh_word):
    return word(co2) + word(t_word) + word(rh_word)


conn.queue_read(word(1))
conn.queue_read(sample(812, 0x6667, 0x5EB9))
check_true('read_co2', s.read_co2() == 812.0)
conn.queue_read(word(1))
conn.queue_read(sample(400, 0x0000, 0x5EB9))
check_true('read_temperature_min', s.read_temperature() == -45.0)
conn.queue_read(word(1))
conn.queue_read(sample(400, 0x6667, 0x8000))
check_true('read_humidity', s.read_humidity() == 50.0)

conn.queue_read(word(0x07FF))
check_true('data_ready_true', s.data_ready() is True)
conn.queue_read(word(0xF800))
check_true('data_ready_false', s.data_ready() is False)
conn.writes.clear()
conn.queue_read(sample(1000, 0x6667, 0x5EB9))
m = s.read_measurement()
check_true('read_measurement', m[0] == 1000.0 and abs(m[1] - 25.0) < 0.01 and abs(m[2] - 37.0) < 0.01)
check_true('read_measurement_no_poll', conn.writes == [cmd(0xEC05)])

bad = bytearray(sample(1, 2, 3))
bad[8] ^= 0x01
conn.queue_read(bytes(bad))
check_raises('crc_error_raises', SCD41Error, s.read_measurement)
conn.queue_read(b'\x00\x01')
check_raises('short_read_raises', SCD41Error, s.read_word, 0xE4B8)

# idle-only setters stop and restart a running measurement
conn.writes.clear()
s.set_temperature_offset(5.4)
check_true('set_offset_stop_restart', conn.writes == [STOP, cmd(0x241D, 0x07E6), START])
conn.queue_read(word(1498))
check_true('get_offset', abs(s.get_temperature_offset() - 4.0) < 0.01)
check_raises('offset_negative_rejected', ValueError, s.set_temperature_offset, -0.5)
check_raises('offset_high_rejected', ValueError, s.set_temperature_offset, 175.0)

s.set_altitude(520)
check_true('set_altitude', conn.writes[-2] == cmd(0x2427, 520))
conn.queue_read(word(520))
check_true('get_altitude', s.get_altitude() == 520)
check_raises('altitude_rejected', ValueError, s.set_altitude, 65536)

conn.writes.clear()
s.set_ambient_pressure(101325)
check_true('ambient_pressure_no_stop', conn.writes == [cmd(0xE000, 1013)])
s.set_ambient_pressure(101350)
check_true('ambient_pressure_rounds_up', conn.writes[-1] == cmd(0xE000, 1014))
check_raises('ambient_pressure_negative', ValueError, s.set_ambient_pressure, -1)
check_raises('ambient_pressure_high', ValueError, s.set_ambient_pressure, 6553550)

s.set_auto_calibration(False)
check_true('set_asc_off', conn.writes[-2] == cmd(0x2416, 0))
s.set_auto_calibration(True)
check_true('set_asc_on', conn.writes[-2] == cmd(0x2416, 1))
conn.queue_read(word(1))
check_true('get_asc', s.get_auto_calibration() is True)
conn.queue_read(word(0))
check_true('get_asc_off', s.get_auto_calibration() is False)

conn.writes.clear()
conn.queue_read(word(0x8000 - 20))
check_true('frc_correction', s.force_recalibration(420) == -20)
check_true('frc_sequence', conn.writes == [STOP, cmd(0x362F, 420), START])
conn.writes.clear()
conn.queue_read(word(0xFFFF))
check_raises('frc_failed_raises', SCD41Error, s.force_recalibration, 420)
check_true('frc_failed_restarts', conn.writes[-1] == START)
check_raises('frc_rejected', ValueError, s.force_recalibration, 65536)

conn.queue_read(word(0x1234) + word(0x5678) + word(0x9ABC))
check_true('serial_number', s.serial_number() == 0x123456789ABC)
conn.queue_read(word(0))
check_true('self_test_ok', s.self_test() is True)
conn.queue_read(word(0x0001))
check_true('self_test_fail', s.self_test() is False)

conn.writes.clear()
s.persist_settings()
s.factory_reset()
s.reinit()
check_true('maintenance_commands', conn.writes == [STOP, cmd(0x3615), START, STOP, cmd(0x3632), START,
                                                   STOP, cmd(0x3646), START])

# low-power mode: start stops first, idle commands restart in low power
conn.writes.clear()
s.start_low_power_periodic()
check_true('start_low_power', conn.writes == [STOP, START_LP])
s.set_altitude(0)
check_true('restart_low_power', conn.writes[-1] == START_LP)

# idle: no stop/start around setters
s.stop_periodic()
conn.writes.clear()
s.set_altitude(100)
check_true('idle_no_stop', conn.writes == [cmd(0x2427, 100)])
s.start_periodic()
check_true('start_periodic_from_idle', conn.writes[-1] == START)

# single shot: periodic mode is stopped and restarted around the measurement
conn.writes.clear()
conn.queue_read(sample(650, 0x6667, 0x5EB9))
m = s.measure_single_shot()
check_true('single_shot_values', m[0] == 650.0 and abs(m[1] - 25.0) < 0.01 and abs(m[2] - 37.0) < 0.01)
check_true('single_shot_sequence', conn.writes == [STOP, cmd(0x219D), cmd(0xEC05), START])
conn.writes.clear()
conn.queue_read(sample(0, 0x6667, 0x8000))
m = s.measure_single_shot_rht_only()
check_true('single_shot_rht_values', len(m) == 2 and abs(m[0] - 25.0) < 0.01 and m[1] == 50.0)
check_true('single_shot_rht_sequence', conn.writes == [STOP, cmd(0x2196), cmd(0xEC05), START])
s.stop_periodic()
conn.writes.clear()
conn.queue_read(sample(700, 0x6667, 0x5EB9))
s.measure_single_shot()
check_true('single_shot_idle_no_restart', conn.writes == [cmd(0x219D), cmd(0xEC05)])
bad = bytearray(sample(1, 2, 3))
bad[2] ^= 0x01
conn.queue_read(bytes(bad))
check_raises('single_shot_crc_error', SCD41Error, s.measure_single_shot)
s.start_periodic()

conn.queue_read(word(0xBEEF))
check_true('read_word', s.read_word(0x1234) == 0xBEEF and conn.writes[-1] == cmd(0x1234))
s.write_word(0x2427, 0xBEEF)
check_true('write_word_crc', conn.writes[-1] == bytes([0x24, 0x27, 0xBE, 0xEF, 0x92]))
check_raises('write_word_rejected', ValueError, s.write_word, 0x10000, 0)
check_raises('read_word_rejected', ValueError, s.read_word, -1)

# timeout: 6 s in periodic mode with a fake clock
clock = [0]
scd41._ticks_ms = lambda: clock[0]


def tick(ms):
    clock[0] += ms


scd41._delay_ms = tick
for _ in range(80):
    conn.queue_read(word(0))
check_raises('read_timeout', SCD41Error, s.read)
check_true('read_timeout_after_6s', 6000 <= clock[0] < 6300)

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
