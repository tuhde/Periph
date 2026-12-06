"""MicroPython hardware test for the PCF8577C — an LCD driver that cannot be read back.

Every command is checked for an I²C acknowledge; the panel shows each step
for visual inspection. The display is left in direct drive and cleared.
"""

import time
import _testconfig as cfg
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.pcf8577c import PCF8577CMinimal, PCF8577CFull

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


# The PCF8577C is write-only: every check confirms the chip acknowledges the
# transaction; the panel shows the result for visual inspection.
lcd = PCF8577CMinimal(connection)
print('PASS init')
passed += 1
check_ok('write_segments', lambda: lcd.write_segments(0x0000FFFF))
check_ok('set_segment', lambda: [lcd.set_segment(s) for s in range(1, 33)])
check_ok('write_raw', lambda: lcd.write_raw(bytes([0x55, 0x2A, 0x55, 0x2A])))
check_ok('clear', lcd.clear)

full = PCF8577CFull(connection)
print('PASS full_init')
passed += 1
check_ok('write_bank', lambda: full.write_bank(1, 0x55555555))
check_ok('show_bank', lambda: (full.show_bank(1), full.show_bank(0)))
check_ok('set_mode_duplex', lambda: full.set_mode(True))
check_ok('write_duplex', lambda: full.write_duplex(0x0000FFFF, 0xFFFF0000))
check_ok('set_segment_duplex', lambda: full.set_segment_duplex(1, 2, True))
check_ok('set_mode_direct', lambda: full.set_mode(False))
check_ok('set_subaddress', lambda: full.set_subaddress(0))
check_ok('write_raw_at', lambda: full.write_raw_at(0, bytes([0x0F, 0x00, 0x70, 0x00])))
check_ok('output_expander', lambda: full.output_expander(0x0000000F))
check_ok('restore', lambda: (full.write_duplex(0, 0), full.clear()))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
