import time

import os
from periph.connection.i2c_linux import I2CConnection
from periph.chips.gas.scd30 import SCD30Full

passed = 0
failed = 0

I2C_BUS = int(os.environ.get('LINUX_I2C_BUS', '1'))
I2C_ADDR = int(os.environ.get('I2C_ADDR', '0x61'), 16)

connection = I2CConnection(I2C_BUS, I2C_ADDR)


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


sensor = SCD30Full(connection)
check_true('firmware_version', len(sensor.firmware_version()) == 2)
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
interval = sensor.get_interval()
sensor.set_interval(3)
check_true('interval', sensor.get_interval() == 3)
sensor.set_interval(interval)
asc = sensor.get_auto_calibration()
sensor.set_auto_calibration(not asc)
check_true('auto_calibration', sensor.get_auto_calibration() == (not asc))
sensor.set_auto_calibration(asc)
check_true('forced_calibration', 400 <= sensor.get_forced_calibration() <= 2000)
offset = sensor.get_temperature_offset()
sensor.set_temperature_offset(1.23)
check_true('temperature_offset', abs(sensor.get_temperature_offset() - 1.23) < 0.005)
sensor.set_temperature_offset(offset)
altitude = sensor.get_altitude()
sensor.set_altitude(321)
check_true('altitude', sensor.get_altitude() == 321)
sensor.set_altitude(altitude)
check_true('read_word', sensor.read_word(0x4600) == sensor.get_interval())
sensor.write_word(0x4600, interval)
check_true('write_word', sensor.get_interval() == interval)
sensor.stop()
sensor.start(101300)
check_true('start_pressure_read', 'co2_ppm' in sensor.read())
sensor.start()
sensor.soft_reset()
check_true('soft_reset_read', 'co2_ppm' in sensor.read())
print('===DONE: %d passed, %d failed===' % (passed, failed))
connection.close()
