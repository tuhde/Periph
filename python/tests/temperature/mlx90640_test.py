"""MicroPython hardware test for the MLX90640 — runs against real hardware.

Checks the frame size and plausibility (ambient −40…85 °C, pixels
−40…300 °C), subpage alternation and chess-pattern validity, single pixels,
the raw RAM block, new_data handling, the control-register settings
(refresh rate, resolution, pattern, subpage mode), emissivity, the
bad-pixel list, the EEPROM-write guard and raw register access. No EEPROM
write; the control register is restored at the end.
"""

import time
import machine
import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.mlx90640 import MLX90640Minimal, MLX90640Full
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


def plausible(values):
    return all(-40.0 <= t <= 300.0 for t in values if t == t)


sensor = MLX90640Minimal(connection)
check_true('construct_minimal', isinstance(sensor, MLX90640Minimal))
frame = sensor.read_frame()
check_true('frame_length', len(frame) == 768)
check_true('frame_plausible', plausible(frame))
check_true('frame_mostly_valid', sum(1 for t in frame if t == t) >= 760)
check_true('ambient_plausible', -40.0 <= sensor.read_ambient() <= 85.0)

full = MLX90640Full(connection)
control = full.read_register(0x800D)
check_true('control_default_pattern', bool(control & 0x1000))
sp1, v1 = full.read_subpage()
sp2, v2 = full.read_subpage()
check_true('subpages_alternate', {sp1, sp2} == {0, 1})
check_true('subpage_half_valid', 380 <= sum(1 for t in v1 if t == t) <= 384)
check_true('read_pixel', -40.0 <= full.read_pixel(12, 16) <= 300.0)
check_raises('read_pixel_range', lambda: full.read_pixel(0, 32))
raw = full.read_raw()
check_true('read_raw', len(raw) == 832 and raw[778] != 0)

full.clear_data_ready()
check_true('data_ready_cleared', not full.data_ready())
time.sleep(1.2)
check_true('data_ready_set', full.data_ready())

full.set_refresh_rate(4)
check_true('refresh_rate', full.get_refresh_rate() == 4.0)
check_raises('refresh_rate_invalid', lambda: full.set_refresh_rate(3))
full.set_resolution(19)
check_true('resolution', full.get_resolution() == 19)
check_true('frame_19bit', plausible(full.read_frame()))
full.set_resolution(18)
full.set_subpage_mode('subpage1')
check_true('subpage_mode_reg', full.read_register(0x800D) & 0x0079 == 0x0019)
full.clear_data_ready()
time.sleep(0.6)
check_true('subpage_repeat', full.read_subpage()[0] == 1 and full.read_subpage()[0] == 1)
full.set_subpage_mode('alternate')
full.set_chess_mode(False)
check_true('interleaved', not full.read_register(0x800D) & 0x1000)
full.set_chess_mode(True)

full.set_emissivity(0.95)
check_true('emissivity_get', full.get_emissivity() == 0.95)
check_raises('emissivity_range', lambda: full.set_emissivity(0.0))
full.set_emissivity(1.0)
full.set_reflected_temperature(20.0)
check_true('reflected_frame', plausible(full.read_frame()))
full.set_reflected_temperature(None)

bad = full.bad_pixels()
check_true('bad_pixels_few', len(bad) <= 8)
full.correct_bad_pixels(True)
check_true('corrected_frame_valid', all(t == t for t in full.read_frame()))
full.correct_bad_pixels(False)

check_raises('i2c_address_guard', lambda: full.set_i2c_address(0x34), RuntimeError)
check_raises('write_register_eeprom', lambda: full.write_register(0x240C, 0x1901))
full.write_register(0x800D, control)
check_true('write_register', full.read_register(0x800D) == control)

print('===DONE: %d passed, %d failed===' % (passed, failed))
