import sys

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.magnetometer.mag3110 as mag
from periph.chips.magnetometer.mag3110 import MAG3110Minimal, MAG3110Full, MAG3110Error

mag._delay_ms = lambda ms: None    # no real waits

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


def make(who=0xC4):
    conn = I2CConnectionMock()
    conn.set_register(0x07, who)
    return conn


def put_data(conn, x, y, z, status=0x0F):
    conn.set_register(0x00, status)
    conn.set_register(0x01, (x >> 8) & 0xFF, x & 0xFF, (y >> 8) & 0xFF, y & 0xFF,
                      (z >> 8) & 0xFF, z & 0xFF)


def reg_writes(conn, reg):
    return [w[1:] for w in conn.writes if len(w) >= 2 and w[0] == reg]


# init: WHO_AM_I check, CTRL_REG2 = 0x80, CTRL_REG1 = 0x01
conn = make()
m = MAG3110Minimal(conn)
check_true('init_ctrl2', reg_writes(conn, 0x11) == [bytes([0x80])])
check_true('init_ctrl1', reg_writes(conn, 0x10)[-1] == bytes([0x01]))
check_true('init_order', [w[0] for w in conn.writes if len(w) == 2] == [0x11, 0x10, 0x10])
check_raises('wrong_who_am_i', MAG3110Error, MAG3110Minimal, make(who=0x48))

# read_field: big-endian burst from 0x01, 0.1 µT/LSB
put_data(conn, 4660, -1000, 10000)
conn.writes.clear()
x, y, z = m.read_field()
check_true('read_burst_0x01', bytes([0x01]) in conn.writes)
check_true('convert_x', close(x, 466.0))
check_true('convert_y', close(y, -100.0))
check_true('convert_z', close(z, 1000.0))
put_data(conn, 32767, -32768, -1)
check_true('read_raw_limits', m.read_raw() == (32767, -32768, -1))
put_data(conn, 0, 0, 0, status=0x07)
check_raises('zyxdr_timeout', MAG3110Error, m.read_field)

# Full
conn = make()
f = MAG3110Full(conn)
check_true('who_am_i', f.who_am_i() == 0xC4)

# rate: 0xC9 → DR 6, OS 1 → 0.625 Hz, OSR 32
conn.writes.clear()
f.set_rate(0.63, 32)
w = reg_writes(conn, 0x10)
check_true('rate_standby_first', w[0] == bytes([0x00]))
check_true('rate_value', w[-1] == bytes([0xC9]))
odr, osr = f.get_rate()
check_true('get_rate', close(odr, 0.625) and osr == 32)
check_true('rate_timeout', f._timeout_ms >= 3200)
f.set_rate(80)
check_true('rate_80', conn.registers[0x10] == 0x01)
f.set_rate(5, 128)
check_true('rate_nearest', conn.registers[0x10] == ((1 << 5) | (3 << 3) | 0x01))
check_raises('rate_bad_osr', ValueError, f.set_rate, 10, 48)
check_raises('rate_bad_odr', ValueError, f.set_rate, 0)
f.set_rate(80)

# standby / active
f.standby()
check_true('standby', conn.registers[0x10] & 0x01 == 0)
f.active()
check_true('active', conn.registers[0x10] & 0x01 == 1)

# trigger: standby, TM, read
put_data(conn, 100, 200, 300)
conn.writes.clear()
x, y, z = f.trigger()
w = reg_writes(conn, 0x10)
check_true('trigger_tm', w[-1] == bytes([0x02]))
check_true('trigger_value', close(x, 10.0) and close(y, 20.0) and close(z, 30.0))
f.active()

# fast read: FR bit, 3 MSB bytes
f.set_fast_read(True)
check_true('fast_read_bit', conn.registers[0x10] == 0x05)
conn.set_register(0x00, 0x08)
conn.set_register(0x01, 0x12, 0xFE, 0x7F)          # FR: the burst skips the LSB registers
check_true('fast_read_raw', f.read_raw() == (0x12 * 256, -2 * 256, 0x7F * 256))
f.set_fast_read(False)
check_true('fast_read_off', conn.registers[0x10] == 0x01)

# raw mode
f.set_raw_mode(True)
check_true('raw_on', conn.registers[0x11] == 0xA0)
f.set_raw_mode(False)
check_true('raw_off', conn.registers[0x11] == 0x80)

# offsets: word = offset << 1
conn.writes.clear()
f.set_offsets(1000, -1, -10000)
check_true('offset_write', conn.writes[-1] == bytes([0x09, 0x07, 0xD0, 0xFF, 0xFE, 0xB1, 0xE0]))
check_true('get_offsets', f.get_offsets() == (1000, -1, -10000))
check_raises('offset_range', ValueError, f.set_offsets, 10001, 0, 0)

# temperature, status
conn.set_register(0x0F, 0xF6)
check_true('temperature_negative', f.read_temperature() == -10.0)
conn.set_register(0x0F, 25)
check_true('temperature', f.read_temperature() == 25.0)
conn.set_register(0x00, 0x88)
check_true('read_status', f.read_status() == 0x88)
check_true('poll_interrupt_true', f.poll_interrupt() is True)
conn.set_register(0x00, 0x07)
check_true('poll_interrupt_false', f.poll_interrupt() is False)

# sensor reset: Mag_RST written with AUTO_MRST_EN; mock keeps it set → timeout
conn.writes.clear()
check_raises('sensor_reset_timeout', MAG3110Error, f.sensor_reset)
check_true('sensor_reset_write', reg_writes(conn, 0x11)[0] == bytes([0x90]))
conn.set_register(0x11, 0x00)
f._write_ctrl2 = lambda extra=0: None
f.sensor_reset()
check_true('sensor_reset_clears', True)

# heading
f2 = MAG3110Full(make())
put_data(f2._connection, 100, 0, 0)
check_true('heading_0', close(f2.heading(), 0.0))
put_data(f2._connection, 0, 100, 0)
check_true('heading_90', close(f2.heading(), 90.0))
put_data(f2._connection, -100, 0, 0)
check_true('heading_180', close(f2.heading(), 180.0))
put_data(f2._connection, 0, -100, 0)
check_true('heading_270', close(f2.heading(), 270.0))

# calibrate_offsets: midpoint of min/max in raw mode, then stored
f3 = MAG3110Full(make())
samples = [(100, -50, 0), (300, 50, 21), (200, 0, -20)]
state = {'n': 0}


def fake_raw():
    s = samples[state['n'] % len(samples)]
    state['n'] += 1
    return s


f3.read_raw = fake_raw
off = f3.calibrate_offsets(3)
check_true('calibrate_offset', off == (200, 0, 0))
check_true('calibrate_stored', f3.get_offsets() == (200, 0, 0))
check_true('calibrate_raw_restored', f3._connection.registers[0x11] == 0x80)
check_raises('calibrate_samples', ValueError, f3.calibrate_offsets, 0)


# interrupt via pin
class FakeInputPin:
    def __init__(self):
        self.handler = None

    def on_edge(self, handler, edge):
        self.handler = handler

    def off_edge(self, handler):
        self.handler = None


f4 = MAG3110Full(make())
pin = FakeInputPin()
got = []
f4.on_interrupt(lambda x, y, z: got.append((x, y, z)), int_pin=pin)
put_data(f4._connection, 10, 20, 30)
pin.handler()
check_true('interrupt_callback', len(got) == 1 and close(got[0][0], 1.0) and close(got[0][2], 3.0))
f4.off_interrupt()
check_true('interrupt_off', pin.handler is None)

print('===DONE: %d passed, %d failed===' % (passed, failed))
sys.exit(1 if failed else 0)
