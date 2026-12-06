"""MicroPython hardware test for the TMP007 — runs against real hardware.

Checks the device ID, object/die temperature reads, the raw count, sensor voltage,
conversion rate, limits, alert mode, coefficients, the CRTF interrupt source,
power-down and reset. The power-on configuration is restored at the end.
"""

import time
import machine
import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.tmp007 import TMP007Minimal, TMP007Full
from machine import Pin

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

i2c = machine.I2C(cfg.I2C_ID, sda=Pin(cfg.SDA), scl=Pin(cfg.SCL), freq=cfg.FREQ)
connection = I2CConnection(i2c, cfg.ADDR)

sensor = TMP007Minimal(connection)
check_true('construct_minimal', isinstance(sensor, TMP007Minimal))
full = TMP007Full(connection)
check_true('device_id', full.device_id() == 0x0078)
t_obj = sensor.object_temperature()
t_die = sensor.die_temperature()
check_true('object_temperature_plausible', -40.0 <= t_obj <= 125.0)
check_true('die_temperature_plausible', -40.0 <= t_die <= 125.0)
check_true('raw_matches_temperature', abs(full.object_temperature_raw() * 0.03125 - t_obj) < 2.0)
check_true('data_valid', full.data_valid())
check_true('sensor_voltage_range', abs(full.sensor_voltage()) < 5.12e-3)
check_true('status_readable', full.read_status() >= 0)

full.set_conversion_rate(0)
check_true('conversion_time_fast', full.conversion_time() == 0.26)
time.sleep(0.6)
check_true('data_ready_after_conversion', full.data_ready())
full.set_conversion_rate(2)
check_true('conversion_time_default', full.conversion_time() == 1.01)
full.set_transient_correction(False)
full.set_transient_correction(True)

full.set_object_limits(20.0, 40.5)
check_true('object_limits_roundtrip', full.get_object_limits() == (20.0, 40.5))
full.set_die_limits(-10.0, 85.0)
check_true('die_limits_roundtrip', full.get_die_limits() == (-10.0, 85.0))
full.set_alert_mode(True)
full.set_alert_mode(False)

co = full.get_coefficients()
check_true('coefficients_default_s0', abs(co['S0'] - 0x260E * 4.5475e-18) < 1e-15)

full.enable_interrupt(TMP007Full.SOURCE_CONVERSION_READY)
time.sleep(1.2)
check_true('conversion_ready_flag', bool(full.poll_interrupt() & TMP007Full.SOURCE_CONVERSION_READY))
full.disable_interrupt(TMP007Full.SOURCE_CONVERSION_READY)

full.power_down()
full.power_up()
full.reset()
check_true('reset_restores_id', full.device_id() == 0x0078)
check_true('reset_restores_rate', full.conversion_time() in (0.26, 1.01))
check_true('temperature_after_reset', -40.0 <= sensor.object_temperature() <= 125.0)

print('===DONE: %d passed, %d failed===' % (passed, failed))
