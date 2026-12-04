import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.magnetometer.ist8310 as ist
from periph.chips.magnetometer.ist8310 import IST8310Minimal, IST8310Full, IST8310Error

ist._delay_ms = lambda ms: None    # no real waits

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


def make(wai=0x10):
    conn = I2CConnectionMock()
    conn.set_register(0x00, wai)
    return conn


def put_data(conn, x, y, z, stat1=0x01):
    conn.set_register(0x02, stat1)
    conn.set_register(0x03, x & 0xFF, (x >> 8) & 0xFF, y & 0xFF, (y >> 8) & 0xFF,
                      z & 0xFF, (z >> 8) & 0xFF)


class FakePin:
    def __init__(self):
        self.log = []

    def set(self, value):
        self.log.append(bool(value))


# init: WAI check, AVGCNTL / PDCNTL defaults
conn = make()
m = IST8310Minimal(conn)
check_true('init_defaults', [w for w in conn.writes if len(w) == 2] == [
    bytes([0x41, 0x24]), bytes([0x42, 0xC0])])
check_raises('wrong_wai', IST8310Error, IST8310Minimal, make(wai=0x48))

# read_field: single measurement, 6-byte little-endian burst, 3.3 LSB/µT
put_data(conn, 330, -660, 3300)
conn.writes.clear()
x, y, z = m.read_field()
check_true('read_starts_single', conn.writes[0] == bytes([0x0A, 0x01]))
check_true('read_burst', bytes([0x03]) in conn.writes)
check_true('convert_x', close(x, 100.0))
check_true('convert_y', close(y, -200.0))
check_true('convert_z', close(z, 1000.0))
put_data(conn, 32767, -32768, -1)
x, y, z = m.read_field()
check_true('convert_limits', close(x, 32767 / 3.3) and close(y, -32768 / 3.3) and close(z, -1 / 3.3))
put_data(conn, 0, 0, 0, stat1=0x00)
check_raises('drdy_timeout', IST8310Error, m.read_field)

# Full
conn = make()
f = IST8310Full(conn)
check_true('who_am_i', f.who_am_i() == 0x10)
put_data(conn, 10, 20, -30)
check_true('read_raw', f.read_raw() == (10, 20, -30))
f.set_offset(1.0, 2.0, -3.0)
check_true('get_offset', f.get_offset() == (1.0, 2.0, -3.0))
put_data(conn, 330, 330, 330)
x, y, z = f.read_field()
check_true('offset_subtracted', close(x, 99.0) and close(y, 98.0) and close(z, 103.0))
f.set_offset(0, 0, 0)

# status
conn.set_register(0x02, 0x00)
check_true('data_ready_false', f.data_ready() is False)
check_true('data_overrun_false', f.data_overrun() is False)
conn.set_register(0x02, 0x03)
check_true('data_ready_true', f.data_ready() is True)
check_true('data_overrun_true', f.data_overrun() is True)
conn.set_register(0x02, 0x02)
check_true('data_overrun_only', f.data_ready() is False and f.data_overrun() is True)

# averaging
conn.writes.clear()
f.set_averaging(1, 1)
check_true('avg_1_1', conn.writes[-1] == bytes([0x41, 0x00]))
f.set_averaging(16, 2)
check_true('avg_16_2', conn.writes[-1] == bytes([0x41, 0x0C]))
f.set_averaging(4, 8)
check_true('avg_4_8', conn.writes[-1] == bytes([0x41, 0x1A]))
check_raises('avg_invalid_xz', ValueError, f.set_averaging, 3, 1)
check_raises('avg_invalid_y', ValueError, f.set_averaging, 1, 32)

# soft reset
conn.writes.clear()
f.soft_reset()
check_true('soft_reset', conn.writes == [bytes([0x0B, 0x01]), bytes([0x41, 0x24]), bytes([0x42, 0xC0])])

# reset pin
check_raises('reset_pin_missing', RuntimeError, f.reset_pin)
pin = FakePin()
fp = IST8310Full(make(), rst_pin=pin)
check_true('rst_pin_idle_high', pin.log == [True])
fp._connection.writes.clear()
fp.reset_pin()
check_true('reset_pin_pulse', pin.log == [True, False, True])
check_true('reset_pin_defaults', fp._connection.writes == [bytes([0x41, 0x24]), bytes([0x42, 0xC0])])

# heading
f2 = IST8310Full(make())
put_data(f2._connection, 100, 0, 0)
check_true('heading_0', close(f2.heading(), 0.0))
put_data(f2._connection, 0, 100, 0)
check_true('heading_90', close(f2.heading(), 90.0))
put_data(f2._connection, -100, 0, 0)
check_true('heading_180', close(f2.heading(), 180.0))
put_data(f2._connection, 0, -100, 0)
check_true('heading_270', close(f2.heading(), 270.0))
check_true('heading_declination', close(f2.heading(10.0), 280.0))
put_data(f2._connection, 100, 0, 0)
check_true('heading_wraps', close(f2.heading(-10.0), 350.0))

# calibrate: min/max midpoint
f4 = IST8310Full(make())
state = {'n': 0}
samples = [(330, -165, 0), (990, 165, 66), (660, 0, -66)]


def fake_measure():
    s = samples[min(state['n'], len(samples) - 1)]
    state['n'] += 1
    return s


f4._measure_raw = fake_measure
clock = {'t': 0.0}
ist.time.time = lambda: clock.__setitem__('t', clock['t'] + 1.0) or clock['t']
off = f4.calibrate(2.5)
check_true('calibrate_offset', all(close(a, b) for a, b in zip(off, (200.0, 0.0, 0.0))))
check_true('calibrate_stored', f4.get_offset() == off)

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
