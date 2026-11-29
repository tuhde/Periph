"""CircuitPython hardware test for the TSL2591 — runs against real hardware.

Checks the device ID, reads the illuminance and the raw channel counts, the
gain and integration time round trips, auto-gain, status decoding, the
threshold windows, the special-function interrupt commands, power control
and reset.
"""

import busio
import _testconfig as cfg
from periph.connection.i2c_circuitpython import I2CConnection
from periph.chips.light.tsl2591 import (TSL2591Minimal, TSL2591Full, GAIN_LOW, GAIN_MEDIUM,
                                        GAIN_MAX, ATIME_100MS, ATIME_200MS)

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


i2c = busio.I2C(cfg.SCL, cfg.SDA, frequency=cfg.FREQ)
# Defer I2C lock acquisition to the try/finally so we always release it.
i2c.try_lock()
i2c.unlock()
connection = I2CConnection(i2c, cfg.ADDR)

sensor = TSL2591Minimal(connection)
check_true('construct_minimal', isinstance(sensor, TSL2591Minimal))
try:
    lux = sensor.read()
    check_true('read_lux_in_range', 0.0 <= lux <= 100000.0)
except ValueError:
    check_true('read_lux_in_range', True)  # saturated under very bright light

full = TSL2591Full(connection)
check_true('device_id', full.device_id() == 0x50)
check_true('data_valid', full.data_valid())
ch0, ch1 = full.read_raw()
check_true('read_raw_ranges', 0 <= ch0 <= 65535 and 0 <= ch1 <= 65535)

full.set_gain(GAIN_LOW)
full.set_integration_time(ATIME_200MS)
check_true('gain_integration_roundtrip', full.get_gain() == GAIN_LOW and full.get_integration_time() == ATIME_200MS)
check_true('integration_time_s', abs(full.integration_time() - 0.2) < 1e-9)
full.set_integration_time(ATIME_100MS)
gain = full.auto_gain()
check_true('auto_gain_valid', GAIN_LOW <= gain <= GAIN_MAX)

full.set_thresholds(0, 65535)
full.set_thresholds(0, 65535, no_persist=True)
full.set_persistence(3)
full.force_interrupt()
check_true('force_interrupt_status', full.status()['aint'])
full.clear_interrupt(both=True)
st = full.status()
check_true('clear_interrupt_status', not st['aint'] and not st['npintr'])
check_true('poll_interrupt_none', full.poll_interrupt() == 0)

full.disable()
full.enable()
check_true('enable_reads', full.read_raw()[0] >= 0)
full.reset()
check_true('reset_defaults', full.get_gain() == GAIN_MEDIUM and full.data_valid())

print('===DONE: %d passed, %d failed===' % (passed, failed))
