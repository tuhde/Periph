"""Unit test for the ST7565 / ST7567 driver — mocked display and I²C connections, no hardware."""

from periph.chips.display.st7565 import (ST7565Full, ST7565Minimal, ST7567Full, ST7567Minimal, ST7567SpiFull,
                                         ST7567SpiMinimal)
from periph.connection.display_mock import DisplayConnectionMock
from periph.connection.i2c_mock import I2CConnectionMock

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


def rejects(label, fn):
    try:
        fn()
        check_true(label, False)
    except ValueError:
        check_true(label, True)


def cmds(conn, start=0):
    return bytes(e[1] for e in conn.events[start:] if e[0] == 'command')


def datas(conn, start=0):
    return [e[1] for e in conn.events[start:] if e[0] == 'data']


# ---- ST7565 Minimal: initialization (SPI) -----------------------------------------
c = DisplayConnectionMock()
lcd = ST7565Minimal(c)
SETUP = bytes((0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x27, 0x81, 22))
check_true('geometry_128x64', lcd.width == 128 and lcd.height == 64)
check_true('init_reset_first', c.events[0] == ('reset',))
check_true('init_setup_stream', cmds(c)[:12] == SETUP)
check_true('init_power_sequence', cmds(c)[12:15] == bytes((0x2C, 0x2E, 0x2F)))
clear_addr = b''.join(bytes((0xB0 | p, 0x10, 0x00)) for p in range(9))
check_true('init_clears_pages_0_to_8', cmds(c)[15:-1] == clear_addr)
check_true('init_clear_data_132_zero_bytes', len(datas(c)) == 9 and all(len(d) == 132 and not any(d) for d in datas(c)))
check_true('init_display_on_last', cmds(c)[-1] == 0xAF)

# ---- Minimal: pixels and show -----------------------------------------------------
n0 = len(c.events)
lcd.set_pixel(3, 10)
lcd.set_pixel(127, 63)
lcd.set_pixel(128, 0)       # out of range, ignored
lcd.set_pixel(-1, 5)
check_true('set_pixel_framebuffer_only', len(c.events) == n0)
lcd.show()
check_true('show_page0_column_offset_4', cmds(c, n0)[:3] == bytes((0xB0, 0x10, 0x04)))
check_true('show_8_pages', len(datas(c, n0)) == 8 and all(len(d) == 128 for d in datas(c, n0)))
check_true('show_pixel_page1_col3_bit2', datas(c, n0)[1][3] == 0x04)
check_true('show_pixel_page7_col127_bit7', datas(c, n0)[7][127] == 0x80)
lcd.clear()
n0 = len(c.events)
lcd.show()
check_true('clear_zeroes_framebuffer', not any(any(d) for d in datas(c, n0)))

# ---- Minimal: options and validation ----------------------------------------------
o = DisplayConnectionMock()
lcd2 = ST7565Minimal(o, 128, 64, 4, 7, 3.0, 0, 6, True, False)
check_true('options_setup_stream', cmds(o)[:12] == bytes((0xAE, 0xA3, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0xF8, 0x03,
                                                         0x20, 0x81, 0x00)))
n0 = len(o.events)
lcd2.show()
check_true('seg_reverse_column_132_minus_width_minus_offset', cmds(o, n0)[:3] == bytes((0xB0, 0x10, 0x00)))
o = DisplayConnectionMock()
lcd3 = ST7565Minimal(o, 100, 32, 20)
n0 = len(o.events)
lcd3.show()
check_true('column_offset_20', cmds(o, n0)[:3] == bytes((0xB0, 0x11, 0x04)) and len(datas(o, n0)) == 4)
for label, kwargs in (('invalid_width', {'width': 133}), ('invalid_height_multiple', {'height': 60}),
                      ('invalid_height_max', {'height': 72}), ('invalid_offset', {'column_offset': 5}),
                      ('invalid_bias', {'bias': 8}), ('invalid_ratio_range', {'regulation_ratio': 7.0}),
                      ('invalid_ratio_step', {'regulation_ratio': 4.2}), ('invalid_contrast', {'contrast': 64}),
                      ('invalid_booster', {'booster': 3})):
    rejects(label, lambda: ST7565Minimal(DisplayConnectionMock(), **kwargs))
rejects('st7567_booster_6_invalid', lambda: ST7567SpiMinimal(DisplayConnectionMock(), booster=6))

# ---- ST7567 (I²C) -----------------------------------------------------------------
ic = I2CConnectionMock()
g = ST7567Minimal(ic)
check_true('i2c_software_reset_first', ic.writes[0] == bytes((0x00, 0xE2)))
check_true('i2c_setup_stream', ic.writes[1] == bytes((0x00, 0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00,
                                                     0x24, 0x81, 32)))
check_true('i2c_power_sequence', ic.writes[2] == bytes((0x00, 0x2C, 0x2E, 0x2F)))
check_true('i2c_clear_page0_address', ic.writes[3] == bytes((0x00, 0xB0, 0x10, 0x00)))
check_true('i2c_clear_chunks', [len(w) - 1 for w in ic.writes[4:9]] == [31, 31, 31, 31, 8]
           and all(w[0] == 0x40 for w in ic.writes[4:9]))
check_true('i2c_clears_9_pages', len(ic.writes) == 3 + 9 * 6 + 1)
check_true('i2c_display_on_last', ic.writes[-1] == bytes((0x00, 0xAF)))
n0 = len(ic.writes)
g.show()
check_true('i2c_show_column_offset_0', ic.writes[n0] == bytes((0x00, 0xB0, 0x10, 0x00)))
check_true('i2c_writes_at_most_32_bytes', all(len(w) <= 32 for w in ic.writes))

# ---- Full -------------------------------------------------------------------------
fc = DisplayConnectionMock()
full = ST7565Full(fc)


def sent(action):
    start = len(fc.events)
    action()
    return cmds(fc, start)


check_true('set_contrast', sent(lambda: full.set_contrast(63)) == bytes((0x81, 63)))
rejects('set_contrast_range', lambda: full.set_contrast(64))
check_true('set_regulation_ratio', sent(lambda: full.set_regulation_ratio(5.5)) == b'\x25')
rejects('set_regulation_ratio_step', lambda: full.set_regulation_ratio(5.25))
check_true('set_bias_7', sent(lambda: full.set_bias(7)) == b'\xA3')
check_true('set_bias_9', sent(lambda: full.set_bias(9)) == b'\xA2')
check_true('set_booster_5', sent(lambda: full.set_booster(5)) == b'\xF8\x01')
check_true('set_booster_6', sent(lambda: full.set_booster(6)) == b'\xF8\x03')
rejects('set_booster_invalid', lambda: full.set_booster(7))
check_true('set_power', sent(lambda: full.set_power(True, False, True)) == b'\x2D')
full.set_power(True, True, True)
check_true('display_off', sent(lambda: full.set_display(False)) == b'\xAE')
check_true('display_on', sent(lambda: full.set_display(True)) == b'\xAF')
check_true('sleep', sent(full.sleep) == b'\xAE\xA5')
check_true('wake', sent(full.wake) == b'\xA4\xAF')
full.set_all_on(True)
full.sleep()
check_true('wake_keeps_all_on', sent(full.wake) == b'\xA5\xAF')
check_true('all_on_off', sent(lambda: full.set_all_on(False)) == b'\xA4')
check_true('invert_on', sent(lambda: full.set_invert(True)) == b'\xA7')
check_true('invert_off', sent(lambda: full.set_invert(False)) == b'\xA6')
check_true('start_line', sent(lambda: full.set_start_line(40)) == b'\x68')
full.set_start_line(0)
flip = sent(lambda: full.set_flip(True, True))
check_true('flip_both_commands', flip[:2] == b'\xA1\xC0')
check_true('flip_both_rewrites_at_column_0', flip[2:5] == bytes((0xB0, 0x10, 0x00)))
flip = sent(lambda: full.set_flip(False, False))
check_true('flip_none', flip[:2] == b'\xA0\xC8' and flip[2:5] == bytes((0xB0, 0x10, 0x04)))
check_true('send_command_raw', sent(lambda: full.send_command(0xE3, 0xE3)) == b'\xE3\xE3')

n0 = len(fc.events)
full.show_page(2)
check_true('show_page_2', cmds(fc, n0) == bytes((0xB2, 0x10, 0x04)) and len(datas(fc, n0)[0]) == 128)
n0 = len(fc.events)
full.show_page(8)
check_true('show_page_out_of_range_ignored', len(fc.events) == n0)
full.write_icons(bytes([0xFF, 0x02] * 64))
check_true('write_icons_address', cmds(fc, n0) == bytes((0xB8, 0x10, 0x04)))
check_true('write_icons_bit0_only', datas(fc, n0)[0] == bytes([1, 0] * 64))
rejects('write_icons_length', lambda: full.write_icons(bytes(10)))

# refresh resends every cached setting, the picture and the display state
full.set_contrast(10)
full.set_invert(True)
full.set_start_line(3)
full.set_display(False)
stream = sent(full.refresh)
check_true('refresh_resends_settings', stream[:13] == bytes((0xE2, 0xA2, 0xA0, 0xC8, 0x43, 0xA7, 0xA4, 0xF8, 0x03,
                                                            0x25, 0x81, 10, 0x2F)))
check_true('refresh_restores_display_off', stream[-1] == 0xAE)
full.sleep()
stream = sent(full.refresh)
check_true('refresh_keeps_power_save', stream[6] == 0xA5 and stream[-1] == 0xAE)

# ---- framebuffer drawing ----------------------------------------------------------
full.fill(True)
check_true('fill_on', full.get_pixel(0, 0) and full.get_pixel(127, 63))
full.fill(False)
check_true('fill_off', not full.get_pixel(0, 0) and not full.get_pixel(127, 63))
full.draw_line(0, 0, 9, 9)
check_true('draw_line_diagonal', full.get_pixel(5, 5) and not full.get_pixel(5, 6))
full.fill(False)
full.draw_rect(10, 20, 3, 3, True, True)
check_true('draw_rect_filled', full.get_pixel(12, 22) and not full.get_pixel(13, 22))
full.fill(False)
full.blit(4, 8, bytes((0xFF, 0x01)))
check_true('blit', full.get_pixel(4, 15) and full.get_pixel(5, 8) and not full.get_pixel(5, 9))

# ---- ST7567 Full, I²C and SPI -----------------------------------------------------
gc = I2CConnectionMock()
g = ST7567Full(gc)
g.set_n_line(13)
check_true('n_line_on', gc.writes[-1] == bytes((0x00, 0x85, 12)))
g.set_high_power(True)
check_true('high_power_on', gc.writes[-1] == bytes((0x00, 0xFF, 0x6B, 0xFE)))
k = len(gc.writes)
g.refresh()
refreshed = [w for w in gc.writes[k:] if w[0] == 0x00]
check_true('refresh_resends_st7567a_settings', bytes((0x00, 0x85, 12)) in refreshed
           and bytes((0x00, 0xFF, 0x6B, 0xFE)) in refreshed)
g.set_high_power(False)
check_true('high_power_off', gc.writes[-1] == bytes((0x00, 0xFF, 0x64, 0xFE)))
g.set_n_line(0)
check_true('n_line_off', gc.writes[-1] == bytes((0x00, 0x84)))
rejects('n_line_range', lambda: g.set_n_line(33))
rejects('booster_6_invalid', lambda: g.set_booster(6))

sc = DisplayConnectionMock()
sf = ST7567SpiFull(sc)
check_true('spi_st7567_reset_and_setup', sc.events[0] == ('reset',)
           and cmds(sc)[:12] == bytes((0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x24, 0x81, 32)))
sf.set_n_line(1)
check_true('spi_st7567_n_line', cmds(sc)[-2:] == b'\x85\x00')

print('===DONE: {} passed, {} failed==='.format(passed, failed))
