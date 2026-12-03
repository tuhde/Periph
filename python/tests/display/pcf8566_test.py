"""MicroPython hardware test for the PCF8566 — an LCD driver that cannot be read back.

Every command is checked for an I²C acknowledge; the panel shows each step
for visual inspection. The display is left in 1:4 mode and cleared.
"""

import time
import _testconfig as cfg
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.pcf8566 import PCF8566Minimal, PCF8566Full, SEVEN_SEG, SEG_DP

time.sleep_ms(1)  # >= 1 ms after power-on before the first transfer
i2c = I2C(cfg.I2C_ID, sda=Pin(cfg.SDA), scl=Pin(cfg.SCL), freq=min(cfg.FREQ, 100_000))
connection = I2CConnection(i2c, cfg.ADDR)

passed = 0
failed = 0


def check_ok(label, fn):
    global passed, failed
    try:
        fn()
        print('PASS', label)
        passed += 1
    except Exception as e:
        print('FAIL {}: {}'.format(label, e))
        failed += 1


def check_true(label, condition):
    global passed, failed
    if condition:
        print('PASS', label)
        passed += 1
    else:
        print('FAIL', label)
        failed += 1


# The PCF8566 is write-only: every check confirms the chip acknowledges the
# transaction; the panel shows the result for visual inspection.
lcd = PCF8566Minimal(connection)
print('PASS init')
passed += 1
check_ok('set_digit_7seg', lambda: [lcd.set_digit_7seg(p, SEVEN_SEG[p % 10]) for p in range(12)])
check_ok('write_raw', lambda: lcd.write_raw(0, bytes([SEVEN_SEG[8] | SEG_DP] * 12)))
check_ok('clear', lcd.clear)

full = PCF8566Full(connection)
check_true('columns_per_byte_default', full.columns_per_byte() == 2)
check_ok('disable_enable', lambda: (full.disable(), full.enable()))
check_ok('set_blink', lambda: (full.set_blink(PCF8566Full.BLINK_2_HZ), full.set_blink(PCF8566Full.BLINK_OFF)))
check_ok('set_power_saving', lambda: (full.set_power_saving(True), full.set_power_saving(False)))
check_ok('set_mode_static', lambda: full.set_mode(1, PCF8566Full.BIAS_1_2))
check_true('columns_per_byte_static', full.columns_per_byte() == 8)
check_ok('set_bank', lambda: (full.set_bank(1, 1), full.set_bank(0, 0)))
check_ok('set_blink_alternate', lambda: (full.set_blink(PCF8566Full.BLINK_1_HZ, True), full.set_blink(PCF8566Full.BLINK_OFF)))
check_ok('device_select', lambda: full.device_select(0))
check_ok('restore_1_4', lambda: (full.set_mode(4, PCF8566Full.BIAS_1_3), full.clear()))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
