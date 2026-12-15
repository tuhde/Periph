import os
from periph.connection.i2c_linux import I2CConnection
from periph.connection.charlcd_i2c import I2CCharLcdConnection
from periph.chips.display.st7032 import ST7032Minimal, ST7032Full

I2C_BUS = int(os.environ.get('LINUX_I2C_BUS', '1'))
I2C_ADDR = int(os.environ.get('I2C_ADDR') or '0x3E', 16)

connection = I2CCharLcdConnection(I2CConnection(I2C_BUS, I2C_ADDR))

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
    lcd = ST7032Minimal(connection)
    lcd.clear()
    lcd.print_at(0, 0, 'ST7032 test')
    lcd.set_cursor(30, 5)  # out of range, ignored
    lcd.write('21°C')
    lcd.write_char(0x41)
    lcd.home()
    check('minimal', True)
except Exception as e:
    print('FAIL minimal: {}'.format(e))
    failed += 1

try:
    full = ST7032Full(connection)
    full.display(True)
    full.cursor(True, True)
    full.cursor(False)
    full.set_entry_mode(True, False)
    full.shift_display(True)
    full.shift_display(False)
    full.shift_cursor(True)
    full.shift_cursor(False)
    full.set_ddram_address(0x10)
    full.return_home()
    full.home()
    check('display_control', True)
except Exception as e:
    print('FAIL display_control: {}'.format(e))
    failed += 1

try:
    full.create_char(0, [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00])
    full.print_at(0, 1, '\x00')
    full.set_contrast(40)
    full.set_booster(True)
    full.set_follower(True, 4)
    full.set_bias(False)
    full.set_osc_frequency(4)
    full.set_double_height(True)
    full.set_double_height(False)
    full.icon(False)
    full.write_icon(0, 0)
    full.send_command(0x0C)
    full.send_data(0x2A)
    check('custom_char_and_ext', True)
except Exception as e:
    print('FAIL custom_char_and_ext: {}'.format(e))
    failed += 1

print('===DONE: {} passed, {} failed==='.format(passed, failed))
