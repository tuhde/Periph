import time

import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.gas.sgp40 import SGP40Full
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


sensor = SGP40Full(connection)
check_true('serial_number', 0 < sensor.serial_number() < (1 << 48))
check_true('self_test', sensor.self_test())
r = sensor.read()
check_true('read', 0 < r['voc_raw'] < 0xFFFF and r['voc_index'] == 0)
time.sleep(1)
check_true('read_raw', 0 < sensor.read_raw() < 0xFFFF)
time.sleep(1)
check_true('read_raw_compensated', 0 < sensor.read_raw(45.0, 22.5) < 0xFFFF)
time.sleep(1)
check_true('read_voc_index', 0 <= sensor.read_voc_index() <= 500)
sensor.set_compensation(45.0, 22.5)
time.sleep(1)
check_true('set_compensation', 0 < sensor.read()['voc_raw'] < 0xFFFF)
sensor.set_compensation(None, None)
sensor.reset_algorithm()
check_true('reset_algorithm', sensor.read_voc_index() == 0)
time.sleep(1)
check_true('read_word', sensor.read_word(0x3682) == sensor.serial_number() >> 32)
sensor.write_command(0x260F, bytes([0x80, 0x00, 0x66, 0x66]))
time.sleep(0.05)
sensor.heater_off()
time.sleep(1)
check_true('after_heater_off', 0 < sensor.read_raw() < 0xFFFF)

print('===DONE: %d passed, %d failed===' % (passed, failed))
