import math
import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.magnetometer.ak8975 as ak
from periph.chips.magnetometer.ak8975 import AK8975Minimal, AK8975Full, AK8975Error

ak._delay_ms = lambda ms: None    # no real waits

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


def close(a, b, tol=1e-6):
    return abs(a - b) <= tol


def make(asa=(128, 128, 128), wia=0x48):
    conn = I2CConnectionMock()
    conn.set_register(0x00, wia)
    conn.set_register(0x10, *asa)
    return conn


def put_data(conn, x, y, z, st1=0x01, st2=0x00):
    conn.set_register(0x02, st1)
    conn.set_register(0x03, x & 0xFF, (x >> 8) & 0xFF, y & 0xFF, (y >> 8) & 0xFF,
                      z & 0xFF, (z >> 8) & 0xFF, st2)


# init: WIA check, fuse-ROM access, ASA read, back to power-down
conn = make(asa=(128, 160, 96))
m = AK8975Minimal(conn)
check_true('init_sequence', [w for w in conn.writes if w[0] == 0x0A] == [
    bytes([0x0A, 0x00]), bytes([0x0A, 0x0F]), bytes([0x0A, 0x00])])
check_true('init_reads_asa', conn.writes[3:5] == [bytes([0x10]), bytes([0x0A, 0x00])])
check_raises('wrong_wia', AK8975Error, AK8975Minimal, make(wia=0x49))

# read_field: single measurement, burst read, sensitivity adjustment
conn = make(asa=(128, 160, 96))
m = AK8975Minimal(conn)
put_data(conn, 100, -200, 1000)
conn.writes.clear()
x, y, z = m.read_field()
check_true('read_starts_single', conn.writes[0] == bytes([0x0A, 0x01]))
check_true('read_burst', bytes([0x03]) in conn.writes)
check_true('adjust_x', close(x, 100 * 0.3))
check_true('adjust_y', close(y, -200 * (1 + 32 * 0.5 / 128) * 0.3))
check_true('adjust_z', close(z, 1000 * (1 - 32 * 0.5 / 128) * 0.3))

# datasheet examples
conn = make()
m = AK8975Minimal(conn)
put_data(conn, 0x0FFF, 0x0001, -1)
x, y, z = m.read_field()
check_true('datasheet_max', close(x, 4095 * 0.3) and close(y, 0.3) and close(z, -0.3))
put_data(conn, -4096, 0, 0)
check_true('datasheet_min', close(m.read_field()[0], -4096 * 0.3))

# errors
put_data(conn, 0, 0, 0, st2=0x08)
check_raises('hofl_raises', AK8975Error, m.read_field)
put_data(conn, 0, 0, 0, st2=0x04)
check_raises('derr_raises', AK8975Error, m.read_field)
put_data(conn, 0, 0, 0, st1=0x00)
check_raises('drdy_timeout', AK8975Error, m.read_field)

# Full
conn = make(asa=(130, 128, 126))
f = AK8975Full(conn)
check_true('sensitivity', f.read_sensitivity() == (130, 128, 126))
check_true('who_am_i', f.who_am_i() == 0x48)
conn.set_register(0x01, 0x5A)
check_true('info', f.info() == 0x5A)
put_data(conn, 10, 20, 30)
raw = f.read_raw()
check_true('read_raw', raw == (10, 20, 30))
f.set_offset(1.0, 2.0, -3.0)
check_true('get_offset', f.get_offset() == (1.0, 2.0, -3.0))
put_data(conn, 100, 100, 100)
x, y, z = f.read_field()
check_true('offset_subtracted', close(x, 100 * (1 + 2 * 0.5 / 128) * 0.3 - 1.0)
           and close(y, 100 * 0.3 - 2.0) and close(z, 100 * (1 - 2 * 0.5 / 128) * 0.3 + 3.0))
f.set_offset(0, 0, 0)

# status
put_data(conn, 0, 0, 0, st1=0x01, st2=0x0C)
check_true('read_status', f.read_status() == (True, True, True))
put_data(conn, 0, 0, 0, st1=0x00, st2=0x00)
check_true('read_status_idle', f.read_status() == (False, False, False))
check_true('poll_interrupt_false', f.poll_interrupt() is False)
put_data(conn, 0, 0, 0)
check_true('poll_interrupt_true', f.poll_interrupt() is True)

# heading
f2 = AK8975Full(make())
put_data(f2._connection, 100, 0, 0)
check_true('heading_east', close(f2.heading(), 0.0))
put_data(f2._connection, 0, 100, 0)
check_true('heading_north_y', close(f2.heading(), 90.0))
put_data(f2._connection, -100, 0, 0)
check_true('heading_180', close(f2.heading(), 180.0))
put_data(f2._connection, 0, -100, 0)
check_true('heading_270', close(f2.heading(), 270.0))
check_true('heading_declination', close(f2.heading(10.0), 280.0))
put_data(f2._connection, 100, 0, 0)
check_true('heading_wraps', close(f2.heading(-10.0), 350.0))

# self-test
f3 = AK8975Full(make())
put_data(f3._connection, 10, -20, -500)
f3._connection.writes.clear()
ok, vals = f3.self_test()
check_true('self_test_pass', ok and vals == (10.0, -20.0, -500.0))
w = f3._connection.writes
check_true('self_test_sequence', [x for x in w if x[0] in (0x0A, 0x0C)] == [
    bytes([0x0A, 0x00]), bytes([0x0C, 0x40]), bytes([0x0A, 0x08]), bytes([0x0C, 0x00])])
put_data(f3._connection, 10, -20, -200)
check_true('self_test_z_fail', f3.self_test()[0] is False)
put_data(f3._connection, 101, 0, -500)
check_true('self_test_x_fail', f3.self_test()[0] is False)
put_data(f3._connection, 0, 0, -500, st2=0x08)
check_raises('self_test_overflow', AK8975Error, f3.self_test)
check_true('self_test_clears_astc', f3._connection.writes[-1] == bytes([0x0C, 0x00]))

# power down / disable_i2c
f3._connection.writes.clear()
f3.power_down()
check_true('power_down', f3._connection.writes == [bytes([0x0A, 0x00])])
check_raises('disable_requires_confirm', ValueError, f3.disable_i2c, False)
check_raises('disable_requires_true', ValueError, f3.disable_i2c, 1)
f3._connection.writes.clear()
f3.disable_i2c(True)
check_true('disable_i2c', f3._connection.writes == [bytes([0x0F, 0x1B])])

# calibrate: min/max midpoint
f4 = AK8975Full(make())
state = {'n': 0}
samples = [(100, -50, 0), (300, 50, 20), (200, 0, -20)]
orig = f4._measure_raw


def fake_measure(mode=0x01):
    s = samples[min(state['n'], len(samples) - 1)]
    state['n'] += 1
    return s


f4._measure_raw = fake_measure
clock = {'t': 0.0}
ak.time.time = lambda: clock.__setitem__('t', clock['t'] + 1.0) or clock['t']
off = f4.calibrate(2.5)
check_true('calibrate_offset', all(close(a, b) for a, b in zip(off, (200 * 0.3, 0.0, 0.0))))
check_true('calibrate_stored', f4.get_offset() == off)

# interrupt (pin-less delivery through the handler)
f5 = AK8975Full(make())
got = []
put_data(f5._connection, 100, 0, 0)
f5._poll_stop = True
f5._callback = lambda x, y, z: got.append((x, y, z))
f5._connection.writes.clear()
f5._int_handler()
check_true('interrupt_delivers', len(got) == 1 and close(got[0][0], 30.0))
check_true('interrupt_restarts', f5._connection.writes[-1] == bytes([0x0A, 0x01]))

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
