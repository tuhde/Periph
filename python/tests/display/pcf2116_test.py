import machine
import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.pcf2116 import PCF2116Minimal, PCF2116Full
from machine import Pin, I2C

i2c = I2C(cfg.I2C_ID, sda=Pin(cfg.SDA), scl=Pin(cfg.SCL), freq=cfg.FREQ)
connection = I2CConnection(i2c, cfg.ADDR)

passed = 0
failed = 0


def check(label, condition):
    global passed, failed
    if condition:
        print('PASS ' + label)
        passed += 1
    else:
        print('FAIL ' + label)
        failed += 1


# The chip has no ID register and the drivers are write-only, so the tests check that every
# call completes without a bus error (a NACK raises OSError); the display is judged by eye.
try:
    lcd = PCF2116Minimal(connection)
    lcd.clear()
    lcd.print_at(0, 0, 'PCF2116 test')
    lcd.set_cursor(30, 5)  # out of range, ignored
    lcd.write('café')  # non-ASCII becomes '?'
    lcd.write_char(0x41)
    lcd.home()
    check('minimal', True)
except Exception as e:
    print('FAIL minimal: {}'.format(e))
    failed += 1

try:
    full = PCF2116Full(connection)
    full.configure(PCF2116Full.LAYOUT_2X24, False)
    check('configure', full.lines == 2 and full.columns == 24)
except Exception as e:
    print('FAIL configure: {}'.format(e))
    failed += 1

try:
    full.display(True)
    full.cursor(True, True)
    full.cursor(False, False)
    full.set_entry_mode(True, False)
    full.shift_display(True)
    full.shift_display(False)
    full.shift_cursor(True)
    full.shift_cursor(False)
    full.home()
    check('display_control', True)
except Exception as e:
    print('FAIL display_control: {}'.format(e))
    failed += 1

try:
    full.create_char(0, [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00])
    full.create_char(9, [0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00])
    full.write_chars(bytes([0, 1, 9]))
    check('custom_chars', True)
except Exception as e:
    print('FAIL custom_chars: {}'.format(e))
    failed += 1

try:
    full.reset_by_instruction()
    check('reset_by_instruction', True)
except Exception as e:
    print('FAIL reset_by_instruction: {}'.format(e))
    failed += 1

print('===DONE: {} passed, {} failed==='.format(passed, failed))
