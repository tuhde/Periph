import sys

from periph.connection.i2c_mock import I2CConnectionMock
from periph.connection.output_pin import OutputPin
from periph.connection.charlcd_mock import CharLcdConnectionMock
from periph.connection.charlcd_pcf8574 import PCF8574CharLcdConnection
from periph.connection.charlcd_parallel import ParallelCharLcdConnection
from periph.connection.charlcd_i2c import I2CCharLcdConnection
from periph.chips.display.hd44780 import HD44780Minimal, HD44780Full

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


def raises(fn):
    try:
        fn()
    except ValueError:
        return True
    return False


def cmd(*values):
    return [(False, v) for v in values]


def dat(*values):
    return [(True, v) for v in values]


# --- initialisation -------------------------------------------------------------------
c = CharLcdConnectionMock()
lcd = HD44780Minimal(c)
check_true('init_writes', c.writes == cmd(0x28, 0x08, 0x01, 0x06, 0x0C))
check_true('init_order', c.events[0] == ('reset',) and c.events[1] == ('backlight', True))
check_true('init_waits', c.events == [
    ('reset',), ('backlight', True),
    ('write', False, 0x28), ('delay_us', 100), ('write', False, 0x08), ('delay_us', 100),
    ('write', False, 0x01), ('delay_ms', 10), ('write', False, 0x06), ('delay_us', 100),
    ('write', False, 0x0C), ('delay_us', 100)])

c = CharLcdConnectionMock(interface_bits=8)
HD44780Minimal(c)
check_true('init_8bit_function_set', c.writes[0] == (False, 0x38))
c = CharLcdConnectionMock()
HD44780Minimal(c, 8, 1)
check_true('init_one_line', c.writes[0] == (False, 0x20))
c = CharLcdConnectionMock()
HD44780Full(c, 16, 1, tall_font=True)
check_true('init_tall_font', c.writes[0] == (False, 0x24))
c = CharLcdConnectionMock()
HD44780Full(c, 16, 2, tall_font=True)
check_true('tall_font_ignored_with_2_rows', c.writes[0] == (False, 0x28))
check_true('bad_rows', raises(lambda: HD44780Minimal(CharLcdConnectionMock(), 16, 3)))
check_true('bad_size', raises(lambda: HD44780Minimal(CharLcdConnectionMock(), 40, 4)))
check_true('bad_rom', raises(lambda: HD44780Minimal(CharLcdConnectionMock(), rom='A01')))

# --- cursor and text ------------------------------------------------------------------
c = CharLcdConnectionMock()
lcd = HD44780Full(c, 20, 4)
c.clear_log()
for row, address in enumerate((0x00, 0x40, 0x14, 0x54)):
    lcd.set_cursor(2, row)
    check_true('set_cursor_row%d' % row, c.writes[-1] == (False, 0x80 | (address + 2)))
c.clear_log()
lcd.set_cursor(20, 0)
lcd.set_cursor(0, 4)
lcd.set_cursor(-1, 0)
check_true('set_cursor_out_of_range', c.writes == [])

c.clear_log()
lcd.clear()
check_true('clear', c.events == [('write', False, 0x01), ('delay_ms', 5)])
c.clear_log()
lcd.home()
check_true('home', c.events == [('write', False, 0x02), ('delay_ms', 5)])
c.clear_log()
lcd.write('Hi')
check_true('write', c.events == [('write', True, 0x48), ('delay_us', 100), ('write', True, 0x69), ('delay_us', 100)])
c.clear_log()
lcd.print_at(1, 1, 'X')
check_true('print_at', c.writes == cmd(0xC1) + dat(0x58))
c.clear_log()
lcd.write_char(0x1F4)
check_true('write_char', c.writes == dat(0xF4))

# --- character sets -------------------------------------------------------------------
c.clear_log()
lcd.write('\x00\x07\n\x10\\~}¥→←°αäβßεµμσρ√¢ñöθ∞ΩüΣπ÷█｡ﾟé')
check_true('rom_a00', [v for _, v in c.writes] == [
    0x00, 0x07, 0x0A, 0x3F, 0x3F, 0x3F, 0x7D, 0x5C, 0x7E, 0x7F, 0xDF, 0xE0, 0xE1, 0xE2, 0xE2, 0xE3, 0xE4, 0xE4,
    0xE5, 0xE6, 0xE8, 0xEC, 0xEE, 0xEF, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6, 0xF7, 0xFD, 0xFF, 0xA1, 0xDF, 0x3F])
c2 = CharLcdConnectionMock()
a02 = HD44780Minimal(c2, rom='A02')
c2.clear_log()
a02.write('\\~⌂↑↓→←≤≥απΣστΘΩδ∞♥εƒωμµé°¨ÿ€')
check_true('rom_a02', [v for _, v in c2.writes] == [
    0x5C, 0x7E, 0x7F, 0x18, 0x19, 0x1A, 0x1B, 0x1C, 0x1D, 0x90, 0x93, 0x94, 0x95, 0x97, 0x99, 0x9A, 0x9B, 0x9C,
    0x9D, 0x9E, 0xA8, 0xB8, 0xB5, 0xB5, 0xE9, 0xB0, 0x3F, 0xFF, 0x3F])

# --- display control ------------------------------------------------------------------
c = CharLcdConnectionMock()
lcd = HD44780Full(c)
c.clear_log()
lcd.display(False)
lcd.cursor(True, True)
lcd.display(True)
lcd.cursor(True)
lcd.cursor(False, True)
lcd.cursor(False)
check_true('display_cursor', c.writes == cmd(0x08, 0x0B, 0x0F, 0x0E, 0x0D, 0x0C))
c.clear_log()
lcd.backlight(False)
check_true('backlight', c.events == [('backlight', False)])
c.clear_log()
lcd.set_entry_mode(True, True)
lcd.set_entry_mode(False, False)
lcd.shift_cursor(True)
lcd.shift_cursor(False)
lcd.shift_display(True)
lcd.shift_display(False)
check_true('entry_and_shift', c.writes == cmd(0x07, 0x04, 0x14, 0x10, 0x1C, 0x18))
c.clear_log()
lcd.send_command(0x02)
lcd.send_command(0x80)
lcd.send_data(0x41)
check_true('raw_access', c.events == [('write', False, 0x02), ('delay_ms', 5), ('write', False, 0x80),
                                      ('delay_us', 100), ('write', True, 0x41), ('delay_us', 100)])

# --- custom characters and address tracking -------------------------------------------
heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0xFF]
c = CharLcdConnectionMock()
lcd = HD44780Full(c)
lcd.set_cursor(3, 1)
lcd.write('ab')
c.clear_log()
lcd.create_char(2, heart)
check_true('create_char', c.writes == cmd(0x50) + dat(0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x1F) + cmd(0xC5))


def restored(c, lcd):
    c.clear_log()
    lcd.create_char(0, [0] * 8)
    return c.writes[-1][1] & 0x7F


lcd.shift_cursor(False)
check_true('track_shift_cursor', restored(c, lcd) == 0x44)
lcd.clear()
check_true('track_clear', restored(c, lcd) == 0x00)
lcd.set_ddram_address(0x27)
lcd.write_char(0x20)
check_true('track_wrap_line0', restored(c, lcd) == 0x40)
lcd.set_ddram_address(0x67)
lcd.write_char(0x20)
check_true('track_wrap_line1', restored(c, lcd) == 0x00)
lcd.shift_cursor(False)
check_true('track_wrap_backward', restored(c, lcd) == 0x67)
lcd.home()
check_true('track_home', restored(c, lcd) == 0x00)

# Decrement entry mode: CGRAM is written from its end, and clear() restores increment.
lcd.set_ddram_address(0x05)
lcd.set_entry_mode(False, False)
lcd.write_char(0x20)
c.clear_log()
lcd.create_char(1, [1, 2, 3, 4, 5, 6, 7, 8])
check_true('create_char_decrement', c.writes == cmd(0x4F) + dat(8, 7, 6, 5, 4, 3, 2, 1) + cmd(0x84))
lcd.clear()
c.clear_log()
lcd.create_char(1, [1, 2, 3, 4, 5, 6, 7, 8])
check_true('clear_restores_increment', c.writes[0] == (False, 0x48))

c = CharLcdConnectionMock()
tall = HD44780Full(c, 16, 1, tall_font=True)
c.clear_log()
tall.create_char(3, list(range(10)))
check_true('create_char_tall', c.writes == cmd(0x70) + dat(*range(10)) + cmd(0x80))
check_true('create_char_tall_index', raises(lambda: tall.create_char(4, [0] * 10)))
check_true('create_char_tall_rows', raises(lambda: tall.create_char(0, [0] * 8)))
check_true('create_char_index', raises(lambda: lcd.create_char(8, [0] * 8)))
check_true('create_char_rows', raises(lambda: lcd.create_char(0, [0] * 7)))

# --- PCF8574 link ---------------------------------------------------------------------


class Recorder(PCF8574CharLcdConnection):
    """PCF8574 link whose delays are logged into the I2C mock instead of slept."""

    def delay_us(self, us):
        self._connection.writes.append(('us', us))

    def delay_ms(self, ms):
        self._connection.writes.append(('ms', ms))


i2c = I2CConnectionMock()
link = Recorder(i2c)
check_true('pcf_properties', link.interface_bits == 4 and link.has_backlight)
link.reset_interface()
check_true('pcf_reset', i2c.writes == [
    b'\x08', ('ms', 50), b'\x3c\x38', ('ms', 5), b'\x3c\x38', ('us', 150), b'\x3c\x38', ('us', 150),
    b'\x2c\x28', ('us', 150)])
del i2c.writes[:]
link.write(0x28, False)
check_true('pcf_instruction', i2c.writes == [b'\x2c\x28\x8c\x88'])
del i2c.writes[:]
link.write(0x41, True)
link.write(0x42, True)
check_true('pcf_data_rs_change', i2c.writes == [b'\x49\x4d\x49\x1d\x19', b'\x4d\x49\x2d\x29'])
del i2c.writes[:]
link.set_backlight(False)
link.write(0x41, True)
link.write(0x01, False)
check_true('pcf_backlight_kept', i2c.writes == [b'\x01', b'\x45\x41\x15\x11', b'\x00\x04\x00\x14\x10'])

i2c = I2CConnectionMock()
other = Recorder(i2c, rs=6, rw=5, e=4, backlight=7, d4=0, d5=1, d6=2, d7=3)
other.write(0xA5, True)
check_true('pcf_custom_mapping', i2c.writes == [bytes([0xCA, 0xDA, 0xCA, 0xD5, 0xC5])])

# --- parallel link --------------------------------------------------------------------


class Pin(OutputPin):
    def __init__(self, name, log):
        self.name = name
        self.log = log
        self.level = None

    def set(self, high):
        self.level = 1 if high else 0
        self.log.append((self.name, self.level))


class Parallel(ParallelCharLcdConnection):
    def delay_us(self, us):
        self.log.append(('us', us))

    def delay_ms(self, ms):
        self.log.append(('ms', ms))


def latched(log):
    """(RS, nibble) on every falling edge of E."""
    levels = {'e': 0, 'rs': 0, 'd4': 0, 'd5': 0, 'd6': 0, 'd7': 0}
    out = []
    for name, level in log:
        if name == 'e' and levels['e'] and not level:
            out.append((levels['rs'], levels['d4'] | levels['d5'] << 1 | levels['d6'] << 2 | levels['d7'] << 3))
        if name in levels:
            levels[name] = level
    return out


log = []
pins = [Pin(n, log) for n in ('rs', 'e', 'd4', 'd5', 'd6', 'd7')]
bl = Pin('bl', log)
par = Parallel(*pins, backlight=bl)
par.log = log
check_true('parallel_properties', par.interface_bits == 4 and par.has_backlight
           and not Parallel(*pins).has_backlight)
par.reset_interface()
check_true('parallel_reset_nibbles', latched(log) == [(0, 3), (0, 3), (0, 3), (0, 2)])
check_true('parallel_reset_waits', [v for n, v in log if n == 'ms'] == [50, 5]
           and [v for n, v in log if n == 'us' and v > 1] == [150, 150, 150] and bl.level == 1)
del log[:]
par.write(0xA5, True)
check_true('parallel_write', latched(log) == [(1, 0xA), (1, 0x5)])
check_true('parallel_nibble_timing', log[:9] == [
    ('rs', 1), ('d4', 0), ('d5', 1), ('d6', 0), ('d7', 1), ('us', 1), ('e', 1), ('us', 1), ('e', 0)])
par.set_backlight(False)
check_true('parallel_backlight', bl.level == 0)

# --- native I2C link ------------------------------------------------------------------
i2c = I2CConnectionMock()
native = I2CCharLcdConnection(i2c)
native.delay_ms = lambda ms: None
native.reset_interface()
native.write(0x38, False)
native.write(0x41, True)
native.set_backlight(True)
check_true('native_i2c', i2c.writes == [b'\x00\x38', b'\x40\x41'])
check_true('native_properties', native.interface_bits == 8 and not native.has_backlight)

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(0 if failed == 0 else 1)
