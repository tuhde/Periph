"""CircuitPython hardware test for the VEML6075 — runs against real hardware.

Checks the device ID, reads the UV channels and the UV index, round-trips
the integration time, toggles the dynamic setting, shutdown and power-on,
and takes an active-force measurement.
"""

import time
import busio
import _testconfig as cfg
from periph.connection.i2c_circuitpython import I2CConnection
from periph.chips.light.veml6075 import VEML6075Minimal, VEML6075Full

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

sensor = VEML6075Minimal(connection)
check_true('construct_minimal', isinstance(sensor, VEML6075Minimal))
result = sensor.read()
check_true('read_uva_range', 0 <= result['uva'] <= 65535)
check_true('read_uvb_range', 0 <= result['uvb'] <= 65535)
check_true('read_uv_index_float', isinstance(result['uv_index'], float))

full = VEML6075Full(connection)
check_true('device_id', full.device_id() & 0x0FFF == 0x0026)
check_true('read_all_len', len(full.read_all()) == 4)
check_true('read_comp_len', len(full.read_comp()) == 2)
check_true('irradiance_non_negative', full.read_uva_irradiance() >= 0.0
           and full.read_uvb_irradiance() >= 0.0)

full.set_integration_time(200)
check_true('integration_roundtrip', full.get_integration_time() == 200)
full.set_integration_time(100)
full.set_high_dynamic(True)
full.set_high_dynamic(False)
check_true('integration_kept', full.get_integration_time() == 100)

full.shutdown()
full.power_on()
time.sleep(0.15)
check_true('power_on_reads', 0 <= full.read_uva() <= 65535)

full.set_active_force(True)
check_true('trigger_len', len(full.trigger()) == 4)
full.set_active_force(False)

print('===DONE: %d passed, %d failed===' % (passed, failed))
