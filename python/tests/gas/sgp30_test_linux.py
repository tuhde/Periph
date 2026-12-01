import time

import os
from periph.connection.i2c_linux import I2CConnection
from periph.chips.gas.sgp30 import SGP30Full

passed = 0
failed = 0

I2C_BUS = int(os.environ.get('LINUX_I2C_BUS', '1'))
I2C_ADDR = int(os.environ.get('I2C_ADDR', '0x58'), 16)

connection = I2CConnection(I2C_BUS, I2C_ADDR)


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


sensor = SGP30Full(connection)
check_true('serial_id', 0 < sensor.serial_id() < (1 << 48))
check_true('feature_set', (sensor.feature_set() & 0xF000) == 0x0000)
check_true('self_test', sensor.self_test())
sensor.init_air_quality()
r = sensor.read()
check_true('read_init_phase', r['co2eq_ppm'] == 400 and r['tvoc_ppb'] == 0)
time.sleep(1)
check_true('read_co2eq', 400 <= sensor.read_co2eq() <= 60000)
time.sleep(1)
check_true('read_tvoc', 0 <= sensor.read_tvoc() <= 60000)
h2, ethanol = sensor.read_raw()
check_true('read_raw', 0 < h2 < 0xFFFF and 0 < ethanol < 0xFFFF)
co2eq_base, tvoc_base = sensor.get_baseline()
check_true('get_baseline', 0 <= co2eq_base <= 0xFFFF and 0 <= tvoc_base <= 0xFFFF)
sensor.set_baseline(co2eq_base, tvoc_base)
check_true('set_baseline', 'co2eq_ppm' in sensor.read())
sensor.set_humidity(11.57)
ah = sensor.set_humidity_from_rh(50.0, 25.0)
check_true('set_humidity_from_rh', 11.0 < ah < 12.0)
check_true('read_word', sensor.read_word(0x202F) == sensor.feature_set())
sensor.write_command(0x2061, bytes([0x0B, 0x92]))
check_true('write_command', 'tvoc_ppb' in sensor.read())

connection.close()
print('===DONE: %d passed, %d failed===' % (passed, failed))
