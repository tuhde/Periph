import math
import os
import sys
sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..', '..'))

import periph.chips.gyroscope.fxas21002c as _drv
from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.gyroscope.fxas21002c import FXAS21002CMinimal, FXAS21002CFull

R = _drv

print("=== FXAS21002C Unit Tests ===")

passed = 0
failed = 0


def check(label, condition):
    global passed, failed
    if condition:
        print("PASS", label)
        passed += 1
    else:
        print("FAIL", label)
        failed += 1


def make(cls=FXAS21002CFull):
    conn = I2CConnectionMock()
    conn.set_register(R._REG_WHO_AM_I, 0xD7)
    return conn, cls(conn)


def last_write(conn, reg):
    for w in reversed(conn.writes):
        if len(w) >= 2 and w[0] == reg:
            return w[1]
    return None


# Minimal init
conn, gyro = make(FXAS21002CMinimal)
check("Minimal init writes CTRL_REG0 = 0x03", conn.registers[R._REG_CTRL_REG0] == 0x03)
check("Minimal init ends in Active at 100 Hz", conn.registers[R._REG_CTRL_REG1] == 0x0E)
writes1 = [w for w in conn.writes if w[0] == R._REG_CTRL_REG1]
check("Minimal init: ACTIVE written last, after a Standby write",
      writes1[0][1] == 0x0C and writes1[-1][1] == 0x0E)

# Bad WHO_AM_I
bad = I2CConnectionMock()
bad.set_register(R._REG_WHO_AM_I, 0xD4)
try:
    FXAS21002CMinimal(bad)
    check("init rejects wrong WHO_AM_I", False)
except ValueError:
    check("init rejects wrong WHO_AM_I", True)

# gyro(): big-endian, +-250 dps (7.8125 mdps/LSB)
conn.set_register(R._REG_OUT_X_MSB, 0x01, 0x00, 0x00, 0x00, 0xFF, 0x00)  # X=256, Y=0, Z=-256
x, y, z = gyro.gyro()
exp = 256 * 7.8125e-3 * math.pi / 180.0
check("gyro() big-endian X", abs(x - exp) < 1e-9)
check("gyro() zero Y", y == 0.0)
check("gyro() negative Z", abs(z + exp) < 1e-9)
check("gyro() returns floats", isinstance(x, float))

# Full: configure
conn, full = make()
full.configure(odr=200, full_scale=500, bandwidth=1, double_range=True)
check("configure() CTRL_REG0 BW=01 FS=10", conn.registers[R._REG_CTRL_REG0] == 0x42 | 0x00)
check("configure() CTRL_REG3 FS_DOUBLE", conn.registers[R._REG_CTRL_REG3] & 0x01 == 1)
check("configure() DR=010 and Active kept", conn.registers[R._REG_CTRL_REG1] == 0x0A | 0x02)
conn.set_register(R._REG_OUT_X_MSB, 0x00, 0x64, 0, 0, 0, 0)
check("gyro_dps() uses doubled sensitivity", abs(full.gyro_dps()[0] - 100 * 31.25e-3) < 1e-9)
check("gyro_raw()", full.gyro_raw() == (100, 0, 0))
for bad_args in ({'odr': 100.5}, {'full_scale': 300}, {'bandwidth': 3}):
    try:
        full.configure(**bad_args)
        check("configure() rejects %s" % bad_args, False)
    except ValueError:
        check("configure() rejects %s" % bad_args, True)

# Standby is entered for protected writes and the mode restored
conn, full = make()
conn.writes[:] = []
full.configure(odr=50)
w1 = [w[1] for w in conn.writes if w[0] == R._REG_CTRL_REG1 and len(w) > 1]
check("configure() drops to Standby first", w1[0] & 0x03 == 0)
check("configure() restores Active last", w1[-1] & 0x03 == 0x02 and (w1[-1] >> 2) & 7 == 4)

# set_mode
conn, full = make()
full.set_mode('standby')
check("set_mode(standby)", conn.registers[R._REG_CTRL_REG1] & 0x03 == 0)
full.set_mode('ready')
check("set_mode(ready)", conn.registers[R._REG_CTRL_REG1] & 0x03 == 0x01)
full.set_mode('active')
check("set_mode(active)", conn.registers[R._REG_CTRL_REG1] & 0x03 == 0x02)
try:
    full.set_mode('sleep')
    check("set_mode rejects bad name", False)
except ValueError:
    check("set_mode rejects bad name", True)

# temperature / status / who_am_i
conn.set_register(R._REG_TEMP, 0xE2)
check("temperature() signed", full.temperature() == -30)
conn.set_register(R._REG_DR_STATUS, 0x08)
check("data_ready() true", full.data_ready() is True)
check("read_status()", full.read_status() == 0x08)
conn.set_register(R._REG_DR_STATUS, 0x07)
check("data_ready() false", full.data_ready() is False)
check("who_am_i()", full.who_am_i() == 0xD7)

# reset tolerates the NACK
conn, full = make()
conn.fail_next_writes(1)
full.reset()
check("reset() tolerates NACK and leaves Standby with defaults",
      conn.registers[R._REG_CTRL_REG1] == 0x0C and conn.registers[R._REG_CTRL_REG0] == 0x03)
check("reset() wrote RST", any(w[:2] == bytes([R._REG_CTRL_REG1, 0x40]) for w in conn.writes))

# high pass
conn, full = make()
full.set_high_pass(True, cutoff=2)
check("set_high_pass() SEL=10 HPF_EN", conn.registers[R._REG_CTRL_REG0] & 0x1C == 0x14)
check("set_high_pass() keeps FS", conn.registers[R._REG_CTRL_REG0] & 0x03 == 0x03)
full.set_high_pass(False)
check("set_high_pass(False)", conn.registers[R._REG_CTRL_REG0] & 0x1C == 0)

# FIFO
conn, full = make()
full.set_fifo('circular', watermark=10)
check("set_fifo(circular, 10)", conn.registers[R._REG_F_SETUP] == 0x4A)
full.set_fifo('stop', watermark=32)
check("set_fifo(stop, 32)", conn.registers[R._REG_F_SETUP] == 0xA0)
full.set_fifo('off')
check("set_fifo(off)", conn.registers[R._REG_F_SETUP] == 0x00)
conn.set_register(R._REG_F_STATUS, 0xC3)
check("fifo_count() masks F_CNT", full.fifo_count() == 3)
conn.set_register(R._REG_F_STATUS, 0x02)
conn.set_register(R._REG_OUT_X_MSB, 0x00, 0x10, 0x00, 0x20, 0x00, 0x30)
samples = full.read_fifo()
check("read_fifo() one burst per sample", len(samples) == 2 and len(samples[0]) == 3)
check("read_fifo() converts to rad/s",
      abs(samples[0][2] - 0x30 * 7.8125e-3 * math.pi / 180.0) < 1e-9)
try:
    full.set_fifo('bogus')
    check("set_fifo rejects mode", False)
except ValueError:
    check("set_fifo rejects mode", True)
full.set_wrap_to_one(True)
check("set_wrap_to_one(True)", conn.registers[R._REG_CTRL_REG3] & 0x08 == 0x08)
full.set_wrap_to_one(False)
check("set_wrap_to_one(False)", conn.registers[R._REG_CTRL_REG3] & 0x08 == 0)

# Rate threshold: 250 dps FS, 7.8125 mdps/LSB -> 1 THS step = 2.0 dps; 100 dps -> THS = 49
conn, full = make()
full.set_rate_threshold(100.0, axes='xz', count=5, latch=True, clear_on_below=True)
check("set_rate_threshold() RT_CFG", conn.registers[R._REG_RT_CFG] == 0x08 | 0x05)
check("set_rate_threshold() RT_THS", conn.registers[R._REG_RT_THS] == 0x80 | 49)
check("set_rate_threshold() RT_COUNT", conn.registers[R._REG_RT_COUNT] == 5)
full.set_rate_threshold(100000.0)
check("set_rate_threshold() clamps THS", conn.registers[R._REG_RT_THS] == 127)
conn.set_register(R._REG_RT_SRC, 0x6A)
check("read_rate_threshold()", full.read_rate_threshold() == 0x6A)

# Interrupts
conn, full = make()
full.set_interrupt_pin(active_high=True, open_drain=True)
check("set_interrupt_pin()", conn.registers[R._REG_CTRL_REG2] & 0x03 == 0x03)
full.enable_interrupt(FXAS21002CFull.SOURCE_DATA_READY, pin=1)
check("enable_interrupt(DRDY, INT1)", conn.registers[R._REG_CTRL_REG2] & 0x0C == 0x0C)
full.enable_interrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD, pin=2)
check("enable_interrupt(RT, INT2)", conn.registers[R._REG_CTRL_REG2] & 0x30 == 0x10)
full.enable_interrupt(FXAS21002CFull.SOURCE_FIFO, pin=1)
check("enable_interrupt(FIFO, INT1)", conn.registers[R._REG_CTRL_REG2] & 0xC0 == 0xC0)
check("enable_interrupt keeps IPOL/PP_OD", conn.registers[R._REG_CTRL_REG2] & 0x03 == 0x03)
full.disable_interrupt(FXAS21002CFull.SOURCE_DATA_READY)
check("disable_interrupt(DRDY)", conn.registers[R._REG_CTRL_REG2] & 0x04 == 0)
conn.set_register(R._REG_INT_SRC_FLAG, 0x0F)
check("poll_interrupt() masks to source bits", full.poll_interrupt() == 0x07)
try:
    full.enable_interrupt(FXAS21002CFull.SOURCE_FIFO, pin=3)
    check("enable_interrupt rejects pin", False)
except ValueError:
    check("enable_interrupt rejects pin", True)

# on_interrupt without an INT pin uses the polling thread
import time
conn, full = make()
seen = []
full.on_interrupt(seen.append)
conn.set_register(R._REG_INT_SRC_FLAG, 0x01)
time.sleep(0.05)
full.off_interrupt()
check("on_interrupt() polling dispatches the status", 0x01 in seen)

# self_test: ST=0 sample then ST=1 sample
conn, full = make()
conn.set_register(R._REG_OUT_X_MSB, 0x00, 0x10, 0x00, 0x20, 0x00, 0x30)
dx = full.self_test()
check("self_test() returns 3 deltas", len(dx) == 3)
check("self_test() restores Active and CTRL_REG0",
      conn.registers[R._REG_CTRL_REG1] == 0x0E and conn.registers[R._REG_CTRL_REG0] == 0x03)
check("self_test() toggled ST", any(w[0] == R._REG_CTRL_REG1 and w[1] & 0x20 for w in conn.writes if len(w) > 1))

print("\n=== DONE: {} passed, {} failed ===".format(passed, failed))
sys.exit(0 if failed == 0 else 1)
