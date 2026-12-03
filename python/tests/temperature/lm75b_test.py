"""MicroPython hardware test for the LM75B — runs against real hardware.

Checks temperature reads, Conf, the Tos/Thyst thresholds, fault queue, OS
polarity and mode, shutdown/wake and the OS model of poll_interrupt.
No power-on default is left changed.
"""

import time
import machine
import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.lm75b import LM75BMinimal, LM75BFull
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

sensor = LM75BMinimal(connection)
check_true('construct_minimal', isinstance(sensor, LM75BMinimal))
full = LM75BFull(connection)
full.write_config(0x00)
time.sleep(0.15)
t = sensor.read_temperature()
check_true('temperature_plausible', -40.0 <= t <= 125.0)
check_true('raw_matches_temperature', abs(full.read_raw() * 0.125 - t) < 1.0)
check_true('default_config', full.read_config() == 0x00)
check_true('default_limits', full.get_tos() == 80.0 and full.get_thyst() == 75.0)

full.set_tos(40.5)
check_true('tos_roundtrip', full.get_tos() == 40.5)
full.set_thyst(-10.5)
check_true('thyst_roundtrip', full.get_thyst() == -10.5)
full.set_tos(80.0)
full.set_thyst(75.0)

full.set_fault_queue(4)
check_true('fault_queue', (full.read_config() >> 3) & 3 == 2)
full.set_fault_queue(1)
full.set_os_polarity(True)
check_true('os_polarity', bool(full.read_config() & 0x04))
full.set_os_polarity(False)
full.set_os_mode(True)
check_true('os_mode', bool(full.read_config() & 0x02))
full.set_os_mode(False)
check_true('config_restored', full.read_config() == 0x00)

full.shutdown()
check_true('shutdown', full.is_shutdown())
full.wake()
check_true('wake', not full.is_shutdown())
time.sleep(0.15)

# Tos below ambient makes the OS model active; restoring the defaults clears it.
full.set_thyst(t - 21.0)
full.set_tos(t - 20.0)
check_true('poll_interrupt_active', full.poll_interrupt())
full.set_tos(80.0)
full.set_thyst(75.0)
check_true('poll_interrupt_clear', not full.poll_interrupt())

print('===DONE: %d passed, %d failed===' % (passed, failed))
