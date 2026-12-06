"""Unit test for the ITG3200 — runs without hardware using the I2C mock.

Verifies the init sequence, the rate/temperature conversions (14.375 LSB per
°/s, 35 + (raw + 13200) / 280), the sample-rate divider and DLPF handling,
clock/standby/sleep read-modify-write through the PWR_MGM shadow, the
software offset and calibration, and the interrupt configuration.
"""

from periph.connection.i2c_mock import I2CConnectionMock
import periph.chips.gyroscope.itg3200 as _drv
from periph.chips.gyroscope.itg3200 import ITG3200Minimal, ITG3200Full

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


def near(a, b, tol=1e-6):
    return abs(a - b) <= tol


def make(cls=ITG3200Full):
    conn = I2CConnectionMock()
    conn.set_register(0x00, 0x68)
    return conn, cls(conn)


def last(conn, reg):
    for w in reversed(conn.writes):
        if len(w) >= 2 and w[0] == reg:
            return w[1]
    return None


def put16(conn, reg, value):
    value &= 0xFFFF
    conn.set_register(reg, value >> 8, value & 0xFF)


# init
conn, g = make(ITG3200Minimal)
check_true('init DLPF_FS = 0x18', conn.registers[0x16] == 0x18)
check_true('init SMPLRT_DIV = 7', conn.registers[0x15] == 7)
check_true('init PWR_MGM = 0x01 (PLL X)', conn.registers[0x3E] == 0x01)

# read_gyro: 14.375 LSB per deg/s
put16(conn, 0x1D, 14375)
put16(conn, 0x1F, -14375)
put16(conn, 0x21, 0)
x, y, z = g.read_gyro()
check_true('read_gyro X = +1000 deg/s', near(x, 1000.0))
check_true('read_gyro Y = -1000 deg/s', near(y, -1000.0))
check_true('read_gyro Z = 0', near(z, 0.0))
put16(conn, 0x1D, -32768)
check_true('read_gyro full negative', near(g.read_gyro()[0], -32768 / 14.375))

# Full
conn, f = make()
put16(conn, 0x1B, -13200)
check_true('temperature raw -13200 = 35 degC', near(f.read_temperature(), 35.0))
put16(conn, 0x1B, 280)
check_true('temperature +280 = 1 degC more', near(f.read_temperature(), 35.0 + (280 + 13200) / 280.0))
put16(conn, 0x1D, 1438)
put16(conn, 0x1F, 0)
put16(conn, 0x21, -1438)
check_true('read_raw', f.read_raw() == (1438, 0, -1438))
t, (rx, ry, rz) = f.read_all()
check_true('read_all', near(t, 35.0 + (280 + 13200) / 280.0) and near(rx, 1438 / 14.375) and near(rz, -1438 / 14.375))
check_true('who_am_i', f.who_am_i() == 0x68)

# sample rate / DLPF
check_true('default sample rate 1 kHz', near(f.get_sample_rate(), 1000.0))
f.set_sample_rate(100)
check_true('set_sample_rate(100) -> SMPLRT_DIV 79', last(conn, 0x15) == 79)
check_true('get_sample_rate = 100', near(f.get_sample_rate(), 100.0))
f.set_dlpf(42)
check_true('set_dlpf(42) -> DLPF_FS 0x1B', last(conn, 0x16) == 0x1B)
check_true('set_dlpf(42) from 8 kHz base keeps 100 Hz -> div 9', last(conn, 0x15) == 9)
f.set_sample_rate(1000)
check_true('1 kHz at 42 Hz low-pass -> div 0', last(conn, 0x15) == 0)
f.set_dlpf(256)
check_true('set_dlpf(256) keeps 1 kHz -> div 7', last(conn, 0x16) == 0x18 and last(conn, 0x15) == 7)
try:
    f.set_sample_rate(10)
    check_true('set_sample_rate(10) at 8 kHz rejected', False)
except ValueError:
    check_true('set_sample_rate(10) at 8 kHz rejected', True)
try:
    f.set_dlpf(99)
    check_true('set_dlpf(99) rejected', False)
except ValueError:
    check_true('set_dlpf(99) rejected', True)
f.set_dlpf(5)
check_true('DLPF_FS keeps FS_SEL = 3 for every setting', last(conn, 0x16) == 0x1E)

# PWR_MGM read-modify-write
conn, f = make()
f.set_clock_source(3)
check_true('set_clock_source(3)', last(conn, 0x3E) == 0x03)
f.set_standby(True, False, True)
check_true('set_standby(x, z) keeps CLK_SEL', last(conn, 0x3E) == (0x20 | 0x08 | 0x03))
f.sleep()
check_true('sleep sets bit 6', last(conn, 0x3E) == (0x40 | 0x28 | 0x03))
f.wake()
check_true('wake clears bit 6', last(conn, 0x3E) == (0x28 | 0x03))
f.set_standby(False, False, False)
check_true('standby cleared', last(conn, 0x3E) == 0x03)
try:
    f.set_clock_source(6)
    check_true('set_clock_source(6) rejected', False)
except ValueError:
    check_true('set_clock_source(6) rejected', True)
conn.writes = []
f.reset()
check_true('reset writes H_RESET first', conn.writes[0] == bytes([0x3E, 0x80]))
check_true('reset re-applies the defaults', last(conn, 0x16) == 0x18 and last(conn, 0x15) == 7 and last(conn, 0x3E) == 0x01)

# offset and calibration
conn, f = make()
f.set_offset(1.0, 2.0, -3.0)
check_true('get_offset', f.get_offset() == (1.0, 2.0, -3.0))
put16(conn, 0x1D, 0)
put16(conn, 0x1F, 0)
put16(conn, 0x21, 0)
x, y, z = f.read_gyro()
check_true('offset subtracted', near(x, -1.0) and near(y, -2.0) and near(z, 3.0))
put16(conn, 0x1D, 144)
put16(conn, 0x1F, -72)
put16(conn, 0x21, 29)
off = f.calibrate(3)
check_true('calibrate stores the mean rate', near(off[0], 144 / 14.375) and near(off[1], -72 / 14.375) and near(off[2], 29 / 14.375))
check_true('calibrated rate reads zero', all(near(v, 0.0) for v in f.read_gyro()))
check_true('read_raw ignores the offset', f.read_raw() == (144, -72, 29))

# interrupt
conn, f = make()
f.configure_interrupt(True, True, False, False)
check_true('configure_interrupt ACTL|OPEN', last(conn, 0x17) == 0xC0)
f.configure_interrupt()
check_true('configure_interrupt defaults latch + any-read clear', last(conn, 0x17) == 0x30)
f.enable_interrupt(ITG3200Full.SOURCE_DATA_READY)
check_true('enable data ready keeps pin config', last(conn, 0x17) == 0x31)
f.enable_interrupt(ITG3200Full.SOURCE_PLL_READY)
check_true('enable PLL ready', last(conn, 0x17) == 0x35)
f.disable_interrupt(ITG3200Full.SOURCE_DATA_READY)
check_true('disable data ready', last(conn, 0x17) == 0x34)
f.configure_interrupt(False, False, True, False)
check_true('configure keeps the enable bits', last(conn, 0x17) == 0x24)
conn.set_register(0x1A, 0x05)
check_true('poll_interrupt returns the status mask', f.poll_interrupt() == 0x05)
conn.set_register(0x1A, 0x00)
check_true('poll_interrupt clear', f.poll_interrupt() == 0)
try:
    f.enable_interrupt(0x02)
    check_true('enable_interrupt rejects other bits', False)
except ValueError:
    check_true('enable_interrupt rejects other bits', True)

print('===DONE: {} passed, {} failed==='.format(passed, failed))
