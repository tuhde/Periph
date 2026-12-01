"""Linux hardware test for the VEML7700 — runs against real hardware.

Checks the device ID, reads lux, the raw ALS and WHITE counts, round-trips
gain, integration time and the threshold window, toggles the threshold
flags, power saving, shutdown and wake, and runs auto-ranging.
"""

import time
import os
from periph.connection.i2c_linux import I2CConnection
from periph.chips.light.veml7700 import VEML7700Minimal, VEML7700Full, I2C_ADDRESS

passed = 0
failed = 0


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


I2C_BUS = int(os.environ.get('LINUX_I2C_BUS', '1'))
I2C_ADDR = int(os.environ.get('I2C_ADDR', hex(I2C_ADDRESS)), 16)

connection = I2CConnection(I2C_BUS, I2C_ADDR)

sensor = VEML7700Minimal(connection)
check_true('construct_minimal', isinstance(sensor, VEML7700Minimal))
lux = sensor.read_lux()
check_true('read_lux_range', isinstance(lux, float) and 0.0 <= lux <= 4405.0)

full = VEML7700Full(connection)
check_true('read_id', full.read_id() & 0xFF == 0x81)
check_true('read_raw_range', 0 <= full.read_raw() <= 65535)
check_true('read_white_range', 0 <= full.read_white() <= 65535)
check_true('resolution_default', abs(full.resolution() - 0.0672) < 1e-6)

full.set_gain(2)
check_true('gain_roundtrip', full.get_gain() == 2.0)
full.set_integration_time(200)
check_true('integration_roundtrip', full.get_integration_time() == 200)
check_true('resolution_changed', abs(full.resolution() - 0.0168) < 1e-6)
full.set_gain(1)
full.set_integration_time(100)

full.set_persistence(4)
full.set_thresholds(100, 20000)
check_true('thresholds_roundtrip', full.get_thresholds() == (100, 20000))
full.enable_threshold_flags(True)
time.sleep(0.25)
check_true('interrupt_flags_mask', full.read_interrupt_flags() & ~0xC000 == 0)
full.enable_threshold_flags(False)
full.set_persistence(1)

full.set_power_saving(1)
full.set_power_saving(1, False)

full.shutdown()
full.wake()
check_true('wake_reads', 0 <= full.read_raw() <= 65535)

lux = full.auto_range()
raw = full.read_raw()
check_true('auto_range_lux', lux >= 0.0)
check_true('auto_range_window', 1000 <= raw <= 30000
           or (full.get_gain(), full.get_integration_time()) in ((0.125, 25), (2.0, 800)))

print('===DONE: %d passed, %d failed===' % (passed, failed))
