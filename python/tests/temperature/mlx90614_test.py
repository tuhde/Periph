"""MicroPython hardware test for the MLX90614 — runs against real hardware.

Checks the object and ambient temperatures, raw IR, RAM/EEPROM reads, flags,
address, ID, configuration, range, an emissivity rewrite with the current
value and the argument checks. Sleep is not exercised (no wake pin).
"""

import time
import machine
import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.mlx90614 import MLX90614Minimal, MLX90614Full
from machine import Pin

i2c = machine.I2C(cfg.I2C_ID, sda=Pin(cfg.SDA), scl=Pin(cfg.SCL), freq=min(cfg.FREQ, 100_000))
ADDR = cfg.ADDR
connection = I2CConnection(i2c, ADDR)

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


def check_raises(label, fn, exc=ValueError):
    global passed, failed
    try:
        fn()
    except exc:
        print('PASS', label)
        passed += 1
        return
    print('FAIL', label)
    failed += 1

sensor = MLX90614Minimal(connection, ADDR)
check_true('construct_minimal', isinstance(sensor, MLX90614Minimal))
full = MLX90614Full(connection, ADDR)
time.sleep(0.3)

t_obj = sensor.read_object_temperature()
check_true('object_plausible', -70.0 <= t_obj <= 380.0)
t_amb = full.read_ambient_temperature()
check_true('ambient_plausible', -40.0 <= t_amb <= 125.0)
check_true('ram_matches_ambient', abs(full.read_ram(0x06) * 0.02 - 273.15 - t_amb) < 1.0)
check_true('raw_ir_int', isinstance(full.read_raw_ir(1), int))
check_true('flags_init', bool(full.read_flags() & MLX90614Full.FLAG_INIT))
check_true('flags_not_busy', not full.read_flags() & MLX90614Full.FLAG_EEBUSY)
check_true('address_matches', full.get_address() == ADDR)
check_true('id_nonzero', full.read_id() != 0)
config = full.get_config()
check_true('config_matches_eeprom', config == full.read_eeprom(0x05))
check_true('fir_code_valid', (config >> 8) & 7 >= 4)
if config & 0x40:
    check_true('object2_plausible', -70.0 <= full.read_object2_temperature() <= 380.0)
else:
    check_raises('object2_single_zone', full.read_object2_temperature, OSError)
to_min, to_max = full.get_range()
check_true('range_ordered', to_min <= to_max)

eps = full.get_emissivity()
check_true('emissivity_range', 0.1 <= eps <= 1.0)
word = full.read_eeprom(0x04)
full.set_emissivity(word / 65535)
check_true('emissivity_roundtrip', full.read_eeprom(0x04) == word)

check_raises('write_eeprom_protected', lambda: full.write_eeprom(0x0F, 0))
check_raises('write_eeprom_id', lambda: full.write_eeprom(0x1C, 0))
check_raises('raw_ir_channel', lambda: full.read_raw_ir(3))
check_raises('wake_without_pin', full.wake, OSError)

print('===DONE: %d passed, %d failed===' % (passed, failed))
