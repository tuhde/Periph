import time

import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.gas.sps30 import SPS30Full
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


sensor = SPS30Full(connection)
check_true('article_code', len(sensor.article_code()) > 0)
check_true('serial_number', len(sensor.serial_number()) > 0)
interval = sensor.get_cleaning_interval()
check_true('get_cleaning_interval', 0 <= interval <= 0xFFFFFFFF)
r = sensor.read()
check_true('read', all(0.0 <= r[k] <= 1000.0 for k in ('pm1_0', 'pm2_5', 'pm4_0', 'pm10')))
check_true('read_order', r['pm1_0'] <= r['pm2_5'] <= r['pm4_0'] <= r['pm10'])
a = sensor.read_all()
check_true('read_all', len(a) == 10 and 0.0 <= a['typical_size_um'] <= 10.0)
n = sensor.read_number_concentration()
check_true('read_number_concentration', 0.0 <= n['nc0_5'] <= n['nc1_0'] <= n['nc10'] <= 3000.0)
check_true('data_ready_after_read', not sensor.data_ready())
time.sleep(1.5)
check_true('data_ready', sensor.data_ready())
check_true('read_word', len(sensor.read_word(0x0202)) == 2)
sensor.stop()
time.sleep(1.5)
check_true('stop', not sensor.data_ready())
sensor.write_command(0x0010, bytes([0x03, 0x00]))
check_true('write_command', len(sensor.read()) == 4)
sensor.reset()
sensor.start()
check_true('reset_start', len(sensor.read()) == 4)
sensor.stop()

print('===DONE: %d passed, %d failed===' % (passed, failed))
