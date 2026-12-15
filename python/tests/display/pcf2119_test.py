import machine
import _testconfig as cfg
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.pcf2119 import PCF2119Minimal, PCF2119Full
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
    lcd = PCF2119Minimal(connection, vlcd=5.0)
    lcd.clear()
    lcd.print_at(0, 0, 'PCF2119 test')
    lcd.set_cursor(30, 5)  # out of range, ignored
    lcd.write('café')  # non-ASCII becomes '?'
    lcd.write_char(0x41)
    lcd.home()
    check('minimal', True)
except Exception as e:
    print('FAIL minimal: {}'.format(e))
    failed += 1

try:
    full = PCF2119Full(connection, vlcd=5.0)
    full.configure(PCF2119Full.LAYOUT_2_LINES)
    check('configure', full.rows == 2 and full.columns == 16)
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
    full.create_char(8, [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00])
    full.create_char(9, [0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00])
    full.write_chars(bytes([8, 9]))
    check('custom_chars', True)
except Exception as e:
    print('FAIL custom_chars: {}'.format(e))
    failed += 1

try:
    full.set_vlcd(5.0)
    full.set_icon_vlcd(5.0)
    full.set_voltage_multiplier(4)
    full.set_temperature_coefficient(0)
    full.set_orientation(True, True)
    full.set_orientation(False, False)
    full.set_screen(False)
    check('voltage_orientation', True)
except Exception as e:
    print('FAIL voltage_orientation: {}'.format(e))
    failed += 1

try:
    full.set_icon(0, True)
    full.set_icon(1, True, True)
    full.set_icon_mode(False, True, False)
    full.set_icon_mode(False, False, False)
    full.clear_icons()
    check('icons', True)
except Exception as e:
    print('FAIL icons: {}'.format(e))
    failed += 1

try:
    full.reset_by_instruction()
    check('reset_by_instruction', True)
except Exception as e:
    print('FAIL reset_by_instruction: {}'.format(e))
    failed += 1

print('===DONE: {} passed, {} failed==='.format(passed, failed))
