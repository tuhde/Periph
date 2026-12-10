import sys
import time
import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.imu.lsm6dsl import LSM6DSLFull

from machine import I2C, Pin

passed = 0
failed = 0

def check_eq(label, got, expected):
    global passed, failed
    if got == expected:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL {}: got 0x{:02X}, expected 0x{:02X}'.format(label, got, expected))
        failed += 1


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


i2c = I2C(cfg.I2C_ID, sda=Pin(cfg.SDA), scl=Pin(cfg.SCL), freq=cfg.FREQ)
connection = I2CConnection(i2c, cfg.ADDR)
imu = LSM6DSLFull(connection)

check_eq('who_am_i', connection.read_reg(0x0F, 1)[0], 0x6A)

ax, ay, az = imu.accel()
check_true('accel magnitude ~1 g', 7.0 < (ax * ax + ay * ay + az * az) ** 0.5 < 12.6)
gx, gy, gz = imu.gyro()
check_true('gyro finite', abs(gx) < 10.0 and abs(gy) < 10.0 and abs(gz) < 10.0)

accel, gyro, t = imu.read_all()
check_true('temperature range', -40.0 < t < 85.0)
check_true('temperature matches', abs(imu.temperature() - t) < 5.0)
rax, ray, raz = imu.accel_raw()
check_true('accel_raw range', -32768 <= rax <= 32767)
rgx, rgy, rgz = imu.gyro_raw()
check_true('gyro_raw range', -32768 <= rgx <= 32767)
check_true('data_ready tuple', len(imu.data_ready()) == 3)

imu.enable_timestamp(True)
time.sleep(0.1)
ts1 = imu.timestamp()
time.sleep(0.1)
check_true('timestamp advances', imu.timestamp() != ts1)

imu.configure_accel(1, 5)
imu.configure_gyro(2, 5)
time.sleep(0.2)
ax2, ay2, az2 = imu.accel()
check_true('accel after reconfig', 7.0 < (ax2 * ax2 + ay2 * ay2 + az2 * az2) ** 0.5 < 12.6)
imu.configure_accel()
imu.configure_gyro()
time.sleep(0.2)

imu.configure_fifo(6, 4, 1, 1, 30)
time.sleep(0.3)
count = imu.fifo_count()
check_true('fifo_count non-zero', count > 0)
data = imu.read_fifo(12)
check_true('read_fifo returns words', len(data) == 24)
imu.reset_fifo()
imu.configure_fifo(0)
time.sleep(0.1)

imu.configure_pedometer()
imu.enable_pedometer(True)
check_true('step_count readable', imu.step_count() >= 0)
imu.enable_pedometer(False)

ok, _ = imu.self_test_accel()
check_true('self_test_accel', ok)
ok, _ = imu.self_test_gyro()
check_true('self_test_gyro', ok)

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(0 if failed == 0 else 1)
