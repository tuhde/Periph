import sys

from periph.connection.i2c_mock import I2CConnectionMock
from periph.chips.display.pcf2119 import PCF2119Minimal, PCF2119Full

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


def ins(*b):
    return [bytes([0x00, x]) for x in b]


INIT_HEAD = ins(0x30, 0x30, 0x30, 0x35, 0x02, 0x04, 0x08, 0x10, 0x42, 0x80, 0xC0, 0x34, 0x08, 0x80, 0x40)

# Minimal init: initialisation by instruction, CGRAM zeroing, clear, entry, display on.
c = I2CConnectionMock()
lcd = PCF2119Minimal(c)
check_true('init_sequence', c.writes == INIT_HEAD + [bytes([0x40]) + bytes(128)]
           + ins(0x01, 0x06, 0x0C))
check_true('constants', PCF2119Minimal.ROWS == 2 and lcd.columns == 16 and lcd.rows == 2)

# vlcd: 5.0 V -> code 40, 2.2 V -> 5, 6.5 V -> 58.
c2 = I2CConnectionMock()
PCF2119Minimal(c2, vlcd=5.0)
check_true('init_vlcd', c2.writes[9] == bytes([0x00, 0x80 | 40]))
c2 = I2CConnectionMock()
PCF2119Minimal(c2, vlcd=2.2)
check_true('vlcd_min', c2.writes[9] == bytes([0x00, 0x85]))
c2 = I2CConnectionMock()
PCF2119Minimal(c2, vlcd=6.5)
check_true('vlcd_max', c2.writes[9] == bytes([0x00, 0xBA]))
check_true('vlcd_low_raises', raises(lambda: PCF2119Minimal(I2CConnectionMock(), vlcd=2.0), ValueError))
check_true('vlcd_high_raises', raises(lambda: PCF2119Minimal(I2CConnectionMock(), vlcd=7.0), ValueError))
check_true('bad_variant', raises(lambda: PCF2119Minimal(I2CConnectionMock(), variant=2116), ValueError))
check_true('bad_charset', raises(lambda: PCF2119Minimal(I2CConnectionMock(), charset='W'), ValueError))
check_true('bad_charset_2113', raises(lambda: PCF2119Minimal(I2CConnectionMock(), 2113, 'R'), ValueError))

lcd.clear()
check_true('clear', c.writes[-1] == bytes([0x00, 0x01]))
lcd.home()
check_true('home', c.writes[-1] == bytes([0x00, 0x02]))

lcd.set_cursor(5, 0)
check_true('set_cursor_row0', c.writes[-1] == bytes([0x00, 0x85]))
lcd.set_cursor(5, 1)
check_true('set_cursor_row1', c.writes[-1] == bytes([0x00, 0xC5]))
n = len(c.writes)
lcd.set_cursor(16, 0)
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

# PCF2113: 12 columns; set E offsets ASCII by 0x80.
c3 = I2CConnectionMock()
l3 = PCF2119Minimal(c3, 2113, 'E')
check_true('pcf2113_columns', l3.columns == 12)
l3.set_cursor(12, 0)
check_true('pcf2113_out_of_range', c3.writes[-1] != bytes([0x00, 0x8C]))
l3.write('A~ ')
check_true('charset_e_offset', c3.writes[-1] == bytes([0x40, 0xC1, 0xFE, 0xA0]))

# Set R: init and clear use the blank 0xA0, never Clear display.
c4 = I2CConnectionMock()
l4 = PCF2119Minimal(c4, 2119, 'r')
check_true('charset_r_init_no_clear', bytes([0x00, 0x01]) not in c4.writes)
check_true('charset_r_init_fill', bytes([0x40]) + bytes([0xA0] * 80) in c4.writes)
c4.writes.clear()
l4.clear()
check_true('charset_r_clear', c4.writes == ins(0x06, 0x80) + [bytes([0x40]) + bytes([0xA0] * 80)]
           + ins(0x02, 0x06))

# Full: layouts.
c = I2CConnectionMock()
full = PCF2119Full(c)
check_true('full_default_init', c.writes[3] == bytes([0x00, 0x35]) and full.rows == 2 and full.columns == 16)
for layout, func, rows, cols in ((PCF2119Full.LAYOUT_1_LINE, 0x30, 1, 32),
                                 (PCF2119Full.LAYOUT_1_LINE_MUX9, 0x36, 1, 16),
                                 (PCF2119Full.LAYOUT_2_LINES, 0x34, 2, 16)):
    full.configure(layout)
    check_true('configure_%d' % layout, c.writes[-1] == bytes([0x00, func])
               and full.rows == rows and full.columns == cols)
check_true('configure_invalid_raises', raises(lambda: full.configure(7), ValueError))
full.configure(PCF2119Full.LAYOUT_1_LINE)
full.set_cursor(31, 0)
check_true('one_line_cursor', c.writes[-1] == bytes([0x00, 0x80 | 31]))
full.configure(PCF2119Full.LAYOUT_2_LINES)

# Display control keeps state across calls.
full.display(False)
check_true('display_off', c.writes[-1] == bytes([0x00, 0x08]))
full.display(True)
check_true('display_on', c.writes[-1] == bytes([0x00, 0x0C]))
full.cursor(True, True)
check_true('cursor_blink', c.writes[-1] == bytes([0x00, 0x0F]))
full.cursor(False)
full.display(True)
check_true('cursor_off', c.writes[-1] == bytes([0x00, 0x0C]))
full.set_entry_mode(True, False)
check_true('entry_inc', c.writes[-1] == bytes([0x00, 0x06]))
full.set_entry_mode(False, True)
check_true('entry_dec_shift', c.writes[-1] == bytes([0x00, 0x05]))
full.set_entry_mode(True)
full.shift_display(True)
check_true('shift_display_right', c.writes[-1] == bytes([0x00, 0x1C]))
full.shift_display(False)
check_true('shift_display_left', c.writes[-1] == bytes([0x00, 0x18]))
full.shift_cursor(True)
check_true('shift_cursor_right', c.writes[-1] == bytes([0x00, 0x14]))
full.shift_cursor(False)
check_true('shift_cursor_left', c.writes[-1] == bytes([0x00, 0x10]))

# Extended table operations: H = 1, instruction, H = 0.
def ext(*b):
    return ins(0x35, *b, 0x34)

c.writes.clear()
full.set_vlcd(5.0)
check_true('set_vlcd', c.writes == ext(0x80 | 40))
c.writes.clear()
full.set_vlcd(None)
check_true('set_vlcd_off', c.writes == ext(0x80))
c.writes.clear()
full.set_icon_vlcd(4.0)
check_true('set_icon_vlcd', c.writes == ext(0xC0 | 27))
check_true('set_vlcd_range', raises(lambda: full.set_vlcd(7.0), ValueError))
c.writes.clear()
full.set_voltage_multiplier(3)
check_true('set_voltage_multiplier', c.writes == ext(0x41))
check_true('set_voltage_multiplier_bad', raises(lambda: full.set_voltage_multiplier(5), ValueError))
for level, code in ((0, 0), (1, 2), (2, 1), (3, 3)):
    c.writes.clear()
    full.set_temperature_coefficient(level)
    check_true('temperature_%d' % level, c.writes == ext(0x10 | code))
check_true('temperature_bad', raises(lambda: full.set_temperature_coefficient(4), ValueError))
c.writes.clear()
full.set_orientation(True, True)
check_true('set_orientation', c.writes == ext(0x07))
full.set_orientation(False, False)
c.writes.clear()
full.set_screen(True)
check_true('set_screen', c.writes == ext(0x03))
full.set_screen(False)

# create_char: CGRAM address through DDRAM bit 6 / CGRAM address, DDRAM address restored.
heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00]
full.set_cursor(3, 1)
c.writes.clear()
full.create_char(2, heart)
check_true('create_char', c.writes == ins(0x80, 0x40 | 16) + [bytes([0x40]) + bytes(heart)] + ins(0xC3))
c.writes.clear()
full.create_char(9, [0xFF] * 8)
check_true('create_char_high', c.writes == ins(0xC0, 0x40 | 8) + [bytes([0x40]) + bytes([0x1F] * 8)] + ins(0xC3))
check_true('create_char_bad_index', raises(lambda: full.create_char(16, heart), ValueError))
check_true('create_char_bad_rows', raises(lambda: full.create_char(0, [0] * 7), ValueError))
full.set_entry_mode(False, False)
c.writes.clear()
full.create_char(0, heart)
check_true('create_char_forces_increment', c.writes[0] == bytes([0x00, 0x06]) and c.writes[-1] == bytes([0x00, 0x04]))
full.set_entry_mode(True, False)

# Icons: icon n is bit 4 - n % 5 of CGRAM address n // 5.
full.set_cursor(0, 0)
c.writes.clear()
full.set_icon(7, True)
check_true('set_icon', c.writes == ins(0x80, 0x41) + [bytes([0x40, 0x04])] + ins(0x80))
c.writes.clear()
full.set_icon(9, True)
check_true('set_icon_same_address', c.writes[2] == bytes([0x40, 0x05]))
c.writes.clear()
full.set_icon(7, False)
check_true('set_icon_off', c.writes[2] == bytes([0x40, 0x01]))
check_true('set_icon_range', raises(lambda: full.set_icon(160, True), ValueError))
c.writes.clear()
full.set_icon(0, True, True)
check_true('set_icon_blink_disabled_no_odd_write', len(c.writes) == 4)

# Blink on: ext write of the icon control bits, then the odd-phase bytes from the icon state.
c.writes.clear()
full.set_icon_mode(False, True, False)
check_true('set_icon_mode_blink', c.writes[:3] == ext(0x0A)
           and c.writes[3:5] == ins(0x80, 0x60))
odd = c.writes[5]
check_true('odd_phase_bytes', len(odd) == 33 and odd[:3] == bytes([0x40, 0x00, 0x01]))
c.writes.clear()
full.set_icon(1, True, True)
check_true('set_icon_blink_enabled_writes_odd', c.writes[2] == bytes([0x40, 0x18])
           and c.writes[6] == bytes([0x40, 0x00]))
c.writes.clear()
full.set_icon_mode(True, False, True)
check_true('set_icon_mode_bits', c.writes == ext(0x0D))
full.set_icon_mode(False, False, False)
c.writes.clear()
full.clear_icons()
check_true('clear_icons', c.writes == ins(0x80, 0x40) + [bytes([0x40]) + bytes(32)] + ins(0x80))
c5 = I2CConnectionMock()
f5 = PCF2119Full(c5, 2113)
c5.writes.clear()
f5.clear_icons()
check_true('clear_icons_2113', c5.writes[2] == bytes([0x40]) + bytes(24))
check_true('set_icon_range_2113', raises(lambda: f5.set_icon(120, True), ValueError))

full.write_chars(bytes([1, 2, 3]))
check_true('write_chars', c.writes[-1] == bytes([0x40, 1, 2, 3]))

# reset_by_instruction repeats the initialisation with the current settings.
c6 = I2CConnectionMock()
f6 = PCF2119Full(c6, vlcd=5.0)
f6.set_voltage_multiplier(3)
f6.configure(PCF2119Full.LAYOUT_1_LINE)
c6.writes.clear()
f6.reset_by_instruction()
check_true('reset_by_instruction', c6.writes[:12] == ins(0x30, 0x30, 0x30, 0x31, 0x02, 0x04, 0x08, 0x10, 0x41,
                                                       0x80 | 40, 0xC0, 0x30))

# read_busy
c.set_register(0x00, 0x85)
check_true('read_busy', full.read_busy() == (True, 5))
c.set_register(0x00, 0x13)
check_true('read_idle', full.read_busy() == (False, 0x13))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(0 if failed == 0 else 1)
