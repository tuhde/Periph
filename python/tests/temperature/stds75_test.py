"""MicroPython hardware test for the STDS75 — runs against real hardware.

Checks temperature reads, CONF, the TOS/THYS thresholds, fault tolerance, OS
polarity and mode, shutdown/wake and the alert model of poll_interrupt.
No power-on default is left changed.
"""

import time
import machine
import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.stds75 import STDS75Minimal, STDS75Full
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

sensor = STDS75Minimal(connection)
check_true('construct_minimal', isinstance(sensor, STDS75Minimal))
full = STDS75Full(connection)
full.write_config(0x00)
time.sleep(0.15)
t = sensor.read_temperature()
check_true('temperature_plausible', -40.0 <= t <= 125.0)
check_true('raw_matches_temperature', abs(full.read_raw() / 256.0 - t) < 1.0)
check_true('default_config', full.read_config() == 0x00)
check_true('default_limits', full.get_tos() == 80.0 and full.get_thys() == 75.0)

full.set_tos(40.5)
check_true('tos_roundtrip', full.get_tos() == 40.5)
full.set_thys(-10.5)
check_true('thys_roundtrip', full.get_thys() == -10.5)
full.set_tos(80.0)
full.set_thys(75.0)

full.set_resolution(12)
check_true('resolution', full.get_resolution() == 12 and full.conversion_time() == 1.2)
full.set_resolution(9)
full.set_fault_tolerance(4)
check_true('fault_tolerance', (full.read_config() >> 3) & 3 == 2)
full.set_fault_tolerance(1)
full.set_polarity(True)
check_true('polarity', bool(full.read_config() & 0x04))
full.set_polarity(False)
full.set_thermostat_mode(True)
check_true('thermostat_mode', bool(full.read_config() & 0x02))
full.set_thermostat_mode(False)
check_true('config_restored', full.read_config() == 0x00)

full.shutdown()
check_true('shutdown', full.is_shutdown())
full.wake()
check_true('wake', not full.is_shutdown())
time.sleep(0.15)

# TOS below ambient makes the alert model active; restoring the defaults clears it.
full.set_thys(t - 21.0)
full.set_tos(t - 20.0)
check_true('poll_interrupt_active', full.poll_interrupt())
full.set_tos(80.0)
full.set_thys(75.0)
check_true('poll_interrupt_clear', not full.poll_interrupt())

print('===DONE: %d passed, %d failed===' % (passed, failed))
