import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..', '..'))

try:
    from machine import I2C, Pin
except ImportError:
    print("SKIP: MicroPython I2C not available")
    sys.exit(0)

from periph.connection.i2c_micropython import I2CConnection
from periph.chips.gyroscope.fxas21002c import FXAS21002CMinimal, FXAS21002CFull

print("=== FXAS21002C MicroPython Hardware Test ===")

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

I2C_BUS = int(os.getenv("I2C_BUS", "1"))
I2C_ADDR = int(os.getenv("I2C_ADDR", "0x20"), 0)

try:
    i2c = I2C(I2C_BUS)
    conn = I2CConnection(i2c, I2C_ADDR)
    gyro = FXAS21002CMinimal(conn)
    check("Minimal init", True)

    x, y, z = gyro.gyro()
    check("gyro() returns 3 floats", isinstance(x, float) and isinstance(y, float) and isinstance(z, float))
    print("  Initial reading: x={:.3f} y={:.3f} z={:.3f} rad/s".format(x, y, z))

    gyro_full = FXAS21002CFull(conn)
    check("Full init", True)

    gyro_full.configure(odr=200, full_scale=500, bandwidth=0)
    check("configure()", True)

    gyro_full.set_high_pass(True, cutoff=1)
    check("set_high_pass(True)", True)

    check("who_am_i() == 0xD7", gyro_full.who_am_i() == 0xD7)

    gyro_full.set_fifo(FXAS21002CFull.FIFO_CIRCULAR, watermark=10)
    check("set_fifo()", True)

    x, y, z = gyro_full.gyro()
    check("gyro() after config", isinstance(x, float) and isinstance(y, float) and isinstance(z, float))

    raw_x, raw_y, raw_z = gyro_full.gyro_raw()
    check("gyro_raw() returns ints", isinstance(raw_x, int) and isinstance(raw_y, int) and isinstance(raw_z, int))

    temp = gyro_full.temperature()
    check("temperature() returns int", isinstance(temp, int))

    drdy = gyro_full.data_ready()
    check("data_ready() returns bool", isinstance(drdy, bool))

    check("fifo_count() returns int", isinstance(gyro_full.fifo_count(), int))
    check("read_fifo() returns list", isinstance(gyro_full.read_fifo(), list))
    gyro_full.set_fifo(FXAS21002CFull.FIFO_OFF)

    gyro_full.set_mode(FXAS21002CFull.MODE_STANDBY)
    check("set_mode(standby)", True)
    gyro_full.set_mode(FXAS21002CFull.MODE_ACTIVE)
    check("set_mode(active)", True)

except Exception as e:
    print("FAIL: Hardware test error:", e)
    failed += 1

print("\n=== DONE: {} passed, {} failed ===".format(passed, failed))
sys.exit(0 if failed == 0 else 1)