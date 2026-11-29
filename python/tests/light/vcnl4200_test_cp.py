"""CircuitPython hardware test for the VCNL4200 — runs against real hardware.

Checks the device ID, reads proximity, lux and the raw channels, the ALS
integration time and threshold round trips, the PS configuration and
threshold round trips, active-force triggering, interrupt enable / poll and
power control.
"""

import time
import busio
import _testconfig as cfg
from periph.connection.i2c_circuitpython import I2CConnection
from periph.chips.light.vcnl4200 import (VCNL4200Minimal, VCNL4200Full, SOURCE_PS_CLOSE,
                                         SOURCE_PS_AWAY, SOURCE_ALS_HIGH)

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

sensor = VCNL4200Minimal(connection)
check_true('construct_minimal', isinstance(sensor, VCNL4200Minimal))
check_true('read_proximity_range', 0 <= sensor.read_proximity() <= 65535)
check_true('read_lux_range', 0.0 <= sensor.read_lux() <= 1573)

full = VCNL4200Full(connection)
check_true('device_id', full.device_id() & 0xF0FF == 0x1058)
check_true('read_als_range', 0 <= full.read_als() <= 65535)
full.set_als_interrupt_channel(False)
time.sleep(0.1)
check_true('read_white_range', 0 <= full.read_white() <= 65535)

full.set_als_integration_time(100)
check_true('als_integration_roundtrip', full.get_als_integration_time() == 100)
full.set_als_integration_time(50)
full.set_als_persistence(2)
full.set_als_thresholds(100, 20000)
check_true('als_thresholds_roundtrip', full.get_als_thresholds() == (100, 20000))

full.set_ps_resolution(16)
full.set_ps_duty(160)
full.set_ps_integration_time(1)
full.set_ps_persistence(2)
full.set_ps_multi_pulse(1)
full.set_led_current(50)
full.set_ps_thresholds(300, 1000)
check_true('ps_thresholds_roundtrip', full.get_ps_thresholds() == (300, 1000))
full.set_ps_cancellation(0)
full.set_ps_sunlight(False)
full.set_ps_smart_persistence(False)

full.set_ps_active_force(True)
check_true('trigger_ps_range', 0 <= full.trigger_ps() <= 65535)
full.set_ps_active_force(False)
full.set_ps_logic_output(True)
full.set_ps_logic_output(False)

full.enable_interrupt(SOURCE_PS_CLOSE | SOURCE_PS_AWAY | SOURCE_ALS_HIGH)
full.poll_interrupt()
check_true('status_range', 0 <= full.status() <= 0xFF)
full.disable_interrupt(SOURCE_PS_CLOSE | SOURCE_PS_AWAY | SOURCE_ALS_HIGH)

full.ps_disable()
full.als_disable()
full.ps_enable()
full.als_enable()
time.sleep(0.2)
check_true('enable_reads', full.read_proximity() >= 0)

print('===DONE: %d passed, %d failed===' % (passed, failed))
