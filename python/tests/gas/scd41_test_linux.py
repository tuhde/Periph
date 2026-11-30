import time

import os
from periph.connection.i2c_linux import I2CConnection
from periph.chips.gas.scd41 import SCD41Full

passed = 0
failed = 0

I2C_BUS = int(os.environ.get('LINUX_I2C_BUS', '1'))
I2C_ADDR = int(os.environ.get('I2C_ADDR', '0x62'), 16)

connection = I2CConnection(I2C_BUS, I2C_ADDR)


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


sensor = SCD41Full(connection)
check_true('serial_number', 0 < sensor.serial_number() < (1 << 48))
r = sensor.read()
check_true('read_co2', 0 <= r['co2_ppm'] <= 40000)
check_true('read_temperature', -20 <= r['temperature_c'] <= 60)
check_true('read_humidity', 0 <= r['humidity_rh'] <= 100)
check_true('read_co2_single', 0 <= sensor.read_co2() <= 40000)
check_true('read_temperature_single', -20 <= sensor.read_temperature() <= 60)
check_true('read_humidity_single', 0 <= sensor.read_humidity() <= 100)
check_true('data_ready', sensor.data_ready() in (True, False))
while not sensor.data_ready():
    time.sleep(0.1)
check_true('read_measurement', len(sensor.read_measurement()) == 3)
offset = sensor.get_temperature_offset()
sensor.set_temperature_offset(5.4)
check_true('temperature_offset', abs(sensor.get_temperature_offset() - 5.4) < 0.01)
sensor.set_temperature_offset(offset)
altitude = sensor.get_altitude()
sensor.set_altitude(321)
check_true('altitude', sensor.get_altitude() == 321)
sensor.set_altitude(altitude)
sensor.set_ambient_pressure(101300)
check_true('ambient_pressure_read', 'co2_ppm' in sensor.read())
asc = sensor.get_auto_calibration()
sensor.set_auto_calibration(not asc)
check_true('auto_calibration', sensor.get_auto_calibration() == (not asc))
sensor.set_auto_calibration(asc)
check_true('read_word', sensor.read_word(0xE4B8) <= 0xFFFF)
sensor.write_word(0xE000, 1013)
check_true('write_word', 'co2_ppm' in sensor.read())
sensor.stop_periodic()
sensor.start_low_power_periodic()
check_true('low_power_read', 'co2_ppm' in sensor.read())
sensor.stop_periodic()
sensor.measure_single_shot()                   # discard the first single shot after idle
m = sensor.measure_single_shot()
check_true('single_shot', len(m) == 3 and 0 <= m[0] <= 40000 and -20 <= m[1] <= 60 and 0 <= m[2] <= 100)
m = sensor.measure_single_shot_rht_only()
check_true('single_shot_rht_only', len(m) == 2 and -20 <= m[0] <= 60 and 0 <= m[1] <= 100)
sensor.start_periodic()
check_true('self_test', sensor.self_test())
sensor.reinit()
check_true('reinit_read', 'co2_ppm' in sensor.read())
print('===DONE: %d passed, %d failed===' % (passed, failed))
connection.close()
