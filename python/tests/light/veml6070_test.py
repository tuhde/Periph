import time
import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.light.veml6070 import VEML6070Full
from machine import I2C, Pin

passed = 0
failed = 0

i2c = I2C(cfg.I2C_ID, sda=Pin(cfg.SDA), scl=Pin(cfg.SCL), freq=cfg.FREQ)
connection = I2CConnection(i2c, 0x38)
connection_msb = I2CConnection(i2c, 0x39)
ara = I2CConnection(i2c, 0x18)

def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


sensor = VEML6070Full(connection, connection_msb, ara)
sensor.init()
check_true('init_command', sensor.command() == 0x06)
check_true('integration_time_default', sensor.get_integration_time() == 1)
check_true('refresh_time_300k', abs(sensor.refresh_time(300) - 0.125) < 1e-9)
time.sleep(0.25)
uva = sensor.read_uva()
check_true('read_uva_range', 0 <= uva <= 65535)
check_true('read_irradiance_range', 0 <= sensor.read_irradiance(300) <= 2000)
for factor in (0.5, 2, 4, 1):
    sensor.set_integration_time(factor)
    check_true('integration_time_%s' % factor, sensor.get_integration_time() == factor)
time.sleep(0.25)
check_true('read_uva_after_it', 0 <= sensor.read_uva() <= 65535)
sensor.shutdown()
check_true('shutdown_bit', sensor.command() & 0x01 == 0x01)
sensor.wake()
check_true('wake_bit', sensor.command() == 0x06)
sensor.set_ack(True, 145)
check_true('set_ack_145', sensor.command() == 0x36)
sensor.disable_interrupt()
check_true('disable_interrupt', sensor.command() == 0x16)
sensor.enable_interrupt(102)
check_true('enable_interrupt_102', sensor.command() == 0x26)
check_true('poll_interrupt_value', sensor.poll_interrupt() in (0, 1))
sensor.disable_interrupt()
check_true('poll_interrupt_released', sensor.poll_interrupt() == 0)
time.sleep(0.25)
check_true('read_uva_final', 0 <= sensor.read_uva() <= 65535)

print('===DONE: %d passed, %d failed===' % (passed, failed))
