"""CircuitPython hardware test for the BU9796 — runs against real hardware.

Runs the start sequence, writes segments and raw data, and checks
contrast, duty, frame frequency, all-pixel mode, inversion, display on/off
and the software reset through the REG1/REG2 read-back.
"""

import busio
import _testconfig as cfg
from periph.connection.i2c_circuitpython import I2CConnection
from periph.chips.display.bu9796 import BU9796Minimal, BU9796Full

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

lcd = BU9796Minimal(connection)
check_true('construct_minimal', isinstance(lcd, BU9796Minimal))

try:
    lcd.set_segment(0, 0)
    lcd.set_segment(14, 7)
    lcd.write_raw(5, bytes([0xFF, 0x81]))
    lcd.update()
    lcd.clear()
    check_true('write_segments', True)
except Exception as e:
    check_true('write_segments ({})'.format(e), False)

full = BU9796Full(connection)
check_true('reg2_display_on', bool(full.read_register(2) & 0x04))
check_true('reg2_fixed_bits', full.read_register(2) & 0x30 == 0x20)

full.set_contrast(17)
check_true('reg1_evr', full.read_register(1) & 0x1F == 17)
full.set_contrast(0)
check_true('reg1_evr_zero', full.read_register(1) & 0x1F == 0)

full.set_duty(False)
duty_quarter = bool(full.read_register(1) & 0x40)
full.set_duty(True)
check_true('reg1_duty', duty_quarter and not full.read_register(1) & 0x40)

full.set_frame_rate(233)
check_true('reg1_frsel', bool(full.read_register(1) & 0x80))
full.set_frame_rate(50)
check_true('reg2_frame_frequency', full.read_register(2) >> 6 == 3 and not full.read_register(1) & 0x80)
full.set_frame_rate(80)

full.all_pixels('on')
check_true('reg2_apon', full.read_register(2) & 0x03 == 0x02)
full.all_pixels('off')
check_true('reg2_apoff', full.read_register(2) & 0x03 == 0x01)
full.all_pixels('normal')
check_true('reg2_normal', full.read_register(2) & 0x03 == 0)

full.set_inversion(True)
line = full.read_register(2) & 0x08
full.set_inversion(False)
check_true('reg2_waveform_toggles', line != full.read_register(2) & 0x08)

full.display_off()
check_true('reg2_display_off', not full.read_register(2) & 0x04)
full.display_on()

full.set_segment(4, 3)
check_true('get_pixel', full.get_pixel(4, 3) and not full.get_pixel(4, 2))

full.software_reset()
check_true('software_reset_display_off', not full.read_register(2) & 0x04)
full.update()
full.display_on()
check_true('display_on_after_reset', bool(full.read_register(2) & 0x04))
full.display_off()

print('===DONE: %d passed, %d failed===' % (passed, failed))
