import math
import os
from periph.connection.i2c_linux import I2CConnection
from periph.chips.magnetometer.ist8310 import IST8310Full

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


sensor = IST8310Full(connection)
check_true('who_am_i', sensor.who_am_i() == 0x10)
x, y, z = sensor.read_field()
check_true('read_field', abs(x) < 1600 and abs(y) < 1600 and abs(z) < 2500)
check_true('field_magnitude', 5 < math.sqrt(x * x + y * y + z * z) < 200)
raw = sensor.read_raw()
check_true('read_raw', all(-32768 <= v <= 32767 for v in raw))
check_true('heading', 0 <= sensor.heading(0.0) < 360)
check_true('data_ready_cleared', sensor.data_ready() is False)
check_true('data_overrun', sensor.data_overrun() is False)
sensor.set_averaging(1, 1)
check_true('averaging_1x', sensor.read_field() is not None)
try:
    sensor.set_averaging(3, 1)
    check_true('averaging_invalid', False)
except ValueError:
    check_true('averaging_invalid', True)
sensor.set_offset(1.0, 2.0, 3.0)
check_true('offset', sensor.get_offset() == (1.0, 2.0, 3.0))
sensor.set_offset(0, 0, 0)
sensor.soft_reset()
check_true('soft_reset', sensor.who_am_i() == 0x10)
connection.close()

print('===DONE: %d passed, %d failed===' % (passed, failed))
