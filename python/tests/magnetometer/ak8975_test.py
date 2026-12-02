import math
import time

import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.magnetometer.ak8975 import AK8975Full
from machine import I2C, Pin

passed = 0
failed = 0

i2c = I2C(cfg.I2C_ID, sda=Pin(cfg.SDA), scl=Pin(cfg.SCL), freq=cfg.FREQ)
connection = I2CConnection(i2c, cfg.ADDR)


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


sensor = AK8975Full(connection)
check_true('who_am_i', sensor.who_am_i() == 0x48)
asa = sensor.read_sensitivity()
check_true('sensitivity', all(0 < a < 255 for a in asa))
x, y, z = sensor.read_field()
check_true('read_field', all(abs(v) < 1300 for v in (x, y, z)))
check_true('field_magnitude', 5 < math.sqrt(x * x + y * y + z * z) < 200)
raw = sensor.read_raw()
check_true('read_raw', all(-4096 <= v <= 4095 for v in raw))
check_true('heading', 0 <= sensor.heading(0.0) < 360)
passed_st, vals = sensor.self_test()
check_true('self_test', passed_st)
sensor.set_offset(1.0, 2.0, 3.0)
check_true('offset', sensor.get_offset() == (1.0, 2.0, 3.0))
sensor.set_offset(0, 0, 0)
sensor.read_status()
check_true('status_cleared', sensor.read_status()[0] is False)
sensor.power_down()
check_true('power_down', sensor.read_field() is not None)

print('===DONE: %d passed, %d failed===' % (passed, failed))
