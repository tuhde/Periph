"""MicroPython hardware test for the MLX90632 — runs against real hardware.

Checks object/ambient plausibility, brown_out after init, IDs, raw RAM,
new_data/cycle position, emissivity, step mode with measure_once, the
refresh-rate guard, raw register access and the soft reset. No EEPROM
write and no extended-range switch.
"""

import time
import machine
import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.mlx90632 import MLX90632Minimal, MLX90632Full
from machine import Pin

i2c = machine.I2C(cfg.I2C_ID, sda=Pin(cfg.SDA), scl=Pin(cfg.SCL), freq=cfg.FREQ)
ADDR = cfg.ADDR
connection = I2CConnection(i2c, ADDR, reg_bytes=2)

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


sensor = MLX90632Minimal(connection)
check_true('construct_minimal', isinstance(sensor, MLX90632Minimal))
obj, amb = sensor.read()
check_true('ambient_plausible', -20.0 <= amb <= 85.0)
check_true('object_plausible', -40.0 <= obj <= 200.0)

full = MLX90632Full(connection)
check_true('brown_out_set', bool(full.read_register(0x3FFF) & 0x0100))
check_true('eeprom_idle', not full.read_register(0x3FFF) & 0x0200)
check_true('product_code_nonzero', full.product_code() not in (0x0000, 0xFFFF))
check_true('chip_id_nonzero', any(w not in (0x0000, 0xFFFF) for w in full.chip_id()))
check_true('read_object', -40.0 <= full.read_object() <= 200.0)
amb = full.read_ambient()
check_true('read_ambient', abs(amb - full.read_ambient()) < 1.0)
check_true('read_raw_len', len(full.read_raw()) == 6)
check_true('cycle_position', full.cycle_position() in (1, 2))
full.clear_new_data()
check_true('new_data_cleared', not full.new_data())
time.sleep(2.5)
check_true('new_data_set', full.new_data())

full.set_emissivity(0.95)
check_true('emissivity_get', full.get_emissivity() == 0.95)
full.set_emissivity(1.0)
check_raises('emissivity_range', lambda: full.set_emissivity(0.0))

full.set_mode('step')
check_true('mode_step', full.read_register(0x3001) & 0x0006 == 0x0004)
obj, amb = full.measure_once()
check_true('measure_once', -40.0 <= obj <= 200.0 and -20.0 <= amb <= 85.0)
full.set_mode('continuous')
check_true('mode_continuous', full.read_register(0x3001) & 0x0006 == 0x0006)
check_raises('mode_invalid', lambda: full.set_mode('fast'))

check_true('refresh_rate', full.get_refresh_rate() in (0.5, 1, 2, 4, 8, 16, 32, 64))
check_raises('refresh_rate_guard', lambda: full.set_refresh_rate(2), RuntimeError)
check_raises('write_register_eeprom', lambda: full.write_register(0x24D5, 0))
control = full.read_register(0x3001)
full.write_register(0x3001, control)
check_true('write_register', full.read_register(0x3001) == control)

full.soft_reset()
check_true('soft_reset', bool(full.read_register(0x3FFF) & 0x0100))
check_true('after_reset', -20.0 <= full.read_ambient() <= 85.0)

print('===DONE: %d passed, %d failed===' % (passed, failed))
