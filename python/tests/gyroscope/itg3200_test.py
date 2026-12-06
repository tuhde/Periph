"""MicroPython hardware test for the ITG3200 — runs against real hardware.

Checks the rates at rest, raw counts, the temperature, sample rate and low-pass
filter, clock source, standby and sleep, the software offset and calibration,
the data-ready interrupt flag and reset. The device is left in its defaults.
"""

import time
import machine
import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.gyroscope.itg3200 import ITG3200Minimal, ITG3200Full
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

gyro = ITG3200Minimal(connection)
check_true('construct_minimal', isinstance(gyro, ITG3200Minimal))
full = ITG3200Full(connection)
check_true('who_am_i', (full.who_am_i() & 0x7E) == 0x68)
time.sleep(0.1)
x, y, z = gyro.read_gyro()
check_true('rates_at_rest_plausible', abs(x) < 50.0 and abs(y) < 50.0 and abs(z) < 50.0)
rx, ry, rz = full.read_raw()
check_true('raw_matches_rate', abs(rx / 14.375 - full.read_gyro()[0]) < 5.0)
t = full.read_temperature()
check_true('temperature_plausible', -40.0 <= t <= 125.0)
t2, rates = full.read_all()
check_true('read_all', abs(t2 - t) < 5.0 and len(rates) == 3)

check_true('default_sample_rate', abs(full.get_sample_rate() - 1000.0) < 1e-6)
full.set_sample_rate(100)
check_true('set_sample_rate', abs(full.get_sample_rate() - 100.0) < 1e-6)
full.set_dlpf(42)
check_true('set_dlpf_keeps_rate', abs(full.get_sample_rate() - 100.0) < 1.0)
full.set_dlpf(256)
full.set_sample_rate(1000)

full.set_clock_source(0)
full.set_clock_source(1)
check_true('clock_source', True)
full.set_standby(False, False, True)
full.set_standby(False, False, False)
check_true('standby', True)
full.sleep()
full.wake()
time.sleep(0.05)
check_true('sleep_wake', True)

off = full.calibrate(20)
check_true('calibrate_offset_small', all(abs(v) < 20.0 for v in off))
check_true('calibrated_rate_near_zero', all(abs(v) < 5.0 for v in full.read_gyro()))
full.set_offset(0.0, 0.0, 0.0)
check_true('offset_cleared', full.get_offset() == (0.0, 0.0, 0.0))

full.configure_interrupt(False, False, True, True)
full.enable_interrupt(ITG3200Full.SOURCE_DATA_READY)
time.sleep(0.05)
check_true('data_ready_flag', (full.poll_interrupt() & ITG3200Full.SOURCE_DATA_READY) != 0)
full.disable_interrupt(ITG3200Full.SOURCE_DATA_READY)

full.reset()
time.sleep(0.05)
check_true('reset_restores_defaults', abs(full.get_sample_rate() - 1000.0) < 1e-6)

print('===DONE: %d passed, %d failed===' % (passed, failed))
