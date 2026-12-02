import sys

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.display.pcf2116 import PCF2116Minimal, PCF2116Full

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


def raises(fn, exc):
    try:
        fn()
    except exc:
        return True
    return False


# Minimal init: function set 2 x 24, display on, clear, entry mode increment.
c = I2CConnectionMock()
lcd = PCF2116Minimal(c)
check_true('init_sequence', c.writes == [bytes([0x00, 0x28]), bytes([0x00, 0x0C]),
                                         bytes([0x00, 0x01]), bytes([0x00, 0x06])])
check_true('constants', PCF2116Minimal.COLUMNS == 24 and PCF2116Minimal.ROWS == 2)

lcd.clear()
check_true('clear', c.writes[-1] == bytes([0x00, 0x01]))
lcd.home()
check_true('home', c.writes[-1] == bytes([0x00, 0x02]))

lcd.set_cursor(5, 0)
check_true('set_cursor_row0', c.writes[-1] == bytes([0x00, 0x85]))
lcd.set_cursor(5, 1)
check_true('set_cursor_row1', c.writes[-1] == bytes([0x00, 0xC5]))
n = len(c.writes)
lcd.set_cursor(24, 0)
lcd.set_cursor(0, 2)
lcd.set_cursor(-1, 0)
check_true('set_cursor_out_of_range', len(c.writes) == n)

lcd.write('Hi')
check_true('write', c.writes[-1] == bytes([0x40, 0x48, 0x69]))
lcd.write('aé~\x7f')
check_true('write_replaces_non_ascii', c.writes[-1] == bytes([0x40, 0x61, 0x3F, 0x7E, 0x3F]))
n = len(c.writes)
lcd.write('')
check_true('write_empty', len(c.writes) == n)
lcd.write_char(0x1FF)
check_true('write_char', c.writes[-1] == bytes([0x40, 0xFF]))
lcd.print_at(2, 1, 'X')
check_true('print_at', c.writes[-2] == bytes([0x00, 0xC2]) and c.writes[-1] == bytes([0x40, 0x58]))

# Full: init and layouts.
c = I2CConnectionMock()
full = PCF2116Full(c)
check_true('full_default_init', c.writes[0] == bytes([0x00, 0x28]) and full.lines == 2 and full.columns == 24)
for layout, func, lines, cols in ((PCF2116Full.LAYOUT_1X24, 0x20, 1, 24),
                                  (PCF2116Full.LAYOUT_2X12, 0x20, 2, 12),
                                  (PCF2116Full.LAYOUT_2X24, 0x28, 2, 24),
                                  (PCF2116Full.LAYOUT_4X12, 0x2C, 4, 12)):
    full.configure(layout)
    check_true('configure_%d' % layout, c.writes[-1] == bytes([0x00, func])
               and full.lines == lines and full.columns == cols)
full.configure(PCF2116Full.LAYOUT_2X24, True)
check_true('configure_generator', c.writes[-1] == bytes([0x00, 0x2A]))
check_true('configure_invalid_raises', raises(lambda: full.configure(7), ValueError))
c4 = I2CConnectionMock()
PCF2116Full(c4, PCF2116Full.LAYOUT_4X12, True)
check_true('init_with_layout', c4.writes[0] == bytes([0x00, 0x2E]))

full.configure(PCF2116Full.LAYOUT_4X12)
for row, base in enumerate((0x00, 0x20, 0x40, 0x60)):
    full.set_cursor(3, row)
    check_true('four_line_row_%d' % row, c.writes[-1] == bytes([0x00, 0x80 | (base + 3)]))
n = len(c.writes)
full.set_cursor(12, 0)
full.set_cursor(0, 4)
check_true('four_line_out_of_range', len(c.writes) == n)
full.configure(PCF2116Full.LAYOUT_1X24)
full.set_cursor(23, 0)
check_true('one_line_cursor', c.writes[-1] == bytes([0x00, 0x80 | 23]))
full.configure(PCF2116Full.LAYOUT_2X24)

# Display control keeps state across calls.
full.display(False)
check_true('display_off', c.writes[-1] == bytes([0x00, 0x08]))
full.display(True)
check_true('display_on', c.writes[-1] == bytes([0x00, 0x0C]))
full.cursor(True, True)
check_true('cursor_blink', c.writes[-1] == bytes([0x00, 0x0F]))
full.cursor(True, False)
check_true('cursor_only', c.writes[-1] == bytes([0x00, 0x0E]))
full.display(False)
check_true('display_off_keeps_cursor', c.writes[-1] == bytes([0x00, 0x0A]))
full.cursor(False)
full.display(True)
check_true('cursor_off', c.writes[-1] == bytes([0x00, 0x0C]))

full.set_entry_mode(True, False)
check_true('entry_inc', c.writes[-1] == bytes([0x00, 0x06]))
full.set_entry_mode(False, True)
check_true('entry_dec_shift', c.writes[-1] == bytes([0x00, 0x05]))
full.shift_display(True)
check_true('shift_display_right', c.writes[-1] == bytes([0x00, 0x1C]))
full.shift_display(False)
check_true('shift_display_left', c.writes[-1] == bytes([0x00, 0x18]))
full.shift_cursor(True)
check_true('shift_cursor_right', c.writes[-1] == bytes([0x00, 0x14]))
full.shift_cursor(False)
check_true('shift_cursor_left', c.writes[-1] == bytes([0x00, 0x10]))

# create_char
heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00]
full.create_char(2, heart)
check_true('create_char_set_address', c.writes[-3] == bytes([0x00, 0x40 | 16]))
check_true('create_char_data', c.writes[-2] == bytes([0x40]) + bytes(heart))
check_true('create_char_restore_ddram', c.writes[-1] == bytes([0x00, 0x80]))
full.create_char(9, [0xFF] * 8)
check_true('create_char_high_from_zero', c.writes[-3] == bytes([0x00, 0x40]))
data = c.writes[-2]
check_true('create_char_high_data', len(data) == 1 + 80 and data[0] == 0x40
           and data[1 + 16:1 + 24] == bytes(heart) and data[-8:] == bytes([0x1F] * 8))
check_true('create_char_bad_index', raises(lambda: full.create_char(16, heart), ValueError))
check_true('create_char_bad_rows', raises(lambda: full.create_char(0, [0] * 7), ValueError))

full.write_chars(bytes([1, 2, 3]))
check_true('write_chars', c.writes[-1] == bytes([0x40, 1, 2, 3]))

# reset_by_instruction
c5 = I2CConnectionMock()
f5 = PCF2116Full(c5)
c5.writes.clear()
f5.reset_by_instruction()
check_true('reset_by_instruction', c5.writes == [bytes([0x00, 0x30])] * 3 + [
    bytes([0x00, 0x28]), bytes([0x00, 0x0C]), bytes([0x00, 0x01]), bytes([0x00, 0x06])])

# read_busy
c.queue_read(bytes([0x85]))
check_true('read_busy', full.read_busy() == (True, 5) and c.writes[-1] == bytes([0x20]))
c.queue_read(bytes([0x13]))
check_true('read_idle', full.read_busy() == (False, 0x13))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(0 if failed == 0 else 1)
