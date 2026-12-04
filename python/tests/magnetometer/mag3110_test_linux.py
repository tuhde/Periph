import math
import os
from periph.connection.i2c_linux import I2CConnection
from periph.chips.magnetometer.mag3110 import MAG3110Full

passed = 0
failed = 0

I2C_BUS = int(os.environ.get('LINUX_I2C_BUS', '1'))
I2C_ADDR = int(os.environ.get('I2C_ADDR', '0x0E'), 16)

connection = I2CConnection(I2C_BUS, I2C_ADDR)


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


sensor = MAG3110Full(connection)
check_true('who_am_i', sensor.who_am_i() == 0xC4)
x, y, z = sensor.read_field()
check_true('read_field', abs(x) <= 1000 and abs(y) <= 1000 and abs(z) <= 1000)
check_true('field_magnitude', 5 < math.sqrt(x * x + y * y + z * z) < 200)
raw = sensor.read_raw()
check_true('read_raw', all(-30000 <= v <= 30000 for v in raw))
check_true('heading', 0 <= sensor.heading() < 360)
check_true('temperature', -40 <= sensor.read_temperature() <= 125)
sensor.set_rate(10, 32)
odr, osr = sensor.get_rate()
check_true('rate', abs(odr - 10.0) < 0.01 and osr == 32)
check_true('rate_read', sensor.read_field() is not None)
try:
    sensor.set_rate(10, 48)
    check_true('rate_invalid', False)
except ValueError:
    check_true('rate_invalid', True)
sensor.set_rate(80)
sensor.set_offsets(100, -200, 300)
check_true('offsets', sensor.get_offsets() == (100, -200, 300))
sensor.set_offsets(0, 0, 0)
sensor.set_raw_mode(True)
check_true('raw_mode', sensor.read_field() is not None)
sensor.set_raw_mode(False)
sensor.set_fast_read(True)
check_true('fast_read', all(v % 256 == 0 for v in sensor.read_raw()))
sensor.set_fast_read(False)
tx, ty, tz = sensor.trigger()
check_true('trigger', abs(tx) <= 1000 and sensor.read_status() & 0x08 == 0)
sensor.active()
sensor.sensor_reset()
check_true('sensor_reset', sensor.who_am_i() == 0xC4)
check_true('poll_interrupt', sensor.poll_interrupt() in (True, False))

connection.close()
print('===DONE: %d passed, %d failed===' % (passed, failed))
