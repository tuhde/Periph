import os
from periph.connection.i2c_linux import I2CConnection
from periph.connection.charlcd_pcf8574 import PCF8574CharLcdConnection
from periph.chips.display.hd44780 import HD44780Minimal, HD44780Full

I2C_BUS = int(os.environ.get('LINUX_I2C_BUS', '1'))
I2C_ADDR = int(os.environ.get('I2C_ADDR') or '0x27', 16)

connection = PCF8574CharLcdConnection(I2CConnection(I2C_BUS, I2C_ADDR))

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


# The driver is write-only, so the tests check that every call completes without a bus error
# (a NACK raises OSError); the display is judged by eye.
try:
    lcd = HD44780Minimal(connection)
    lcd.clear()
    lcd.print_at(0, 0, 'HD44780 test')
    lcd.set_cursor(30, 5)  # out of range, ignored
    lcd.write('21°C')
    lcd.write_char(0x41)
    lcd.home()
    check('minimal', True)
except Exception as e:
    print('FAIL minimal: {}'.format(e))
    failed += 1

try:
    full = HD44780Full(connection)
    full.display(True)
    full.cursor(True, True)
    full.cursor(False)
    full.set_entry_mode(True, False)
    full.shift_display(True)
    full.shift_display(False)
    full.shift_cursor(True)
    full.shift_cursor(False)
    full.set_ddram_address(0x10)
    full.home()
    check('display_control', True)
except Exception as e:
    print('FAIL display_control: {}'.format(e))
    failed += 1

try:
    full.create_char(0, [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00])
    full.print_at(0, 1, '\x00')
    full.backlight(False)
    full.backlight(True)
    full.send_command(0x0C)
    full.send_data(0x2A)
    check('custom_char_and_raw', True)
except Exception as e:
    print('FAIL custom_char_and_raw: {}'.format(e))
    failed += 1

print('===DONE: {} passed, {} failed==='.format(passed, failed))
