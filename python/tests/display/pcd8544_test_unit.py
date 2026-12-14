"""Unit test for the PCD8544 driver — mocked display connection, no hardware."""

from periph.chips.display.pcd8544 import PCD8544Full, PCD8544Minimal
from periph.connection.display_mock import DisplayConnectionMock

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


def joined(conn, start=0):
    return b''.join(datas(conn, start))


# ---- Minimal: initialization --------------------------------------------------------
c = DisplayConnectionMock()
lcd = PCD8544Minimal(c)
check_true('init_reset_first', c.events[0] == ('reset',))
check_true('init_commands', cmds(c) == bytes((0x21, 0x04, 0x13, 0xBC, 0x20, 0x40, 0x80, 0x0C)))
check_true('init_clears_504_bytes', joined(c) == bytes(504))
check_true('init_normal_mode_last', c.events[-1][0] == 'command' and c.events[-1][1] == 0x0C)

# ---- Minimal: pixels and show -------------------------------------------------------
n0 = len(c.events)
lcd.set_pixel(3, 10)
lcd.set_pixel(83, 47)
lcd.set_pixel(84, 0)
lcd.set_pixel(0, 48)
lcd.set_pixel(-1, 5)
check_true('set_pixel_framebuffer_only', len(c.events) == n0)
lcd.show()
frame = joined(c, n0)
check_true('show_address', cmds(c, n0) == bytes((0x40, 0x80)))
check_true('show_504_bytes', len(frame) == 504)
check_true('show_pixel_bank1_col3_bit2', frame[84 + 3] == 0x04)
check_true('show_pixel_bank5_col83_bit7', frame[503] == 0x80)
check_true('show_out_of_range_ignored', sum(1 for b in frame if b) == 2)
lcd.clear()
n0 = len(c.events)
lcd.show()
check_true('clear_zeroes_framebuffer', joined(c, n0) == bytes(504))

# ---- options and validation ---------------------------------------------------------
o = DisplayConnectionMock()
PCD8544Minimal(o, 90, 7, 3)
check_true('options_commands', cmds(o)[:5] == bytes((0x21, 0x07, 0x17, 0xDA, 0x20)))
for label, kwargs in (('invalid_contrast_high', {'contrast': 91}), ('invalid_contrast_low', {'contrast': -1}),
                      ('invalid_bias', {'bias': 8}), ('invalid_tc', {'temp_coefficient': 4})):
    rejects(label, lambda: PCD8544Minimal(DisplayConnectionMock(), **kwargs))

# ---- Full ---------------------------------------------------------------------------
fc = DisplayConnectionMock()
full = PCD8544Full(fc)


def sent(action):
    start = len(fc.events)
    action()
    return cmds(fc, start)


check_true('set_contrast', sent(lambda: full.set_contrast(90)) == bytes((0x21, 0xDA, 0x20)))
rejects('set_contrast_range', lambda: full.set_contrast(91))
check_true('set_bias', sent(lambda: full.set_bias(4)) == bytes((0x21, 0x14, 0x20)))
rejects('set_bias_range', lambda: full.set_bias(8))
check_true('set_tc', sent(lambda: full.set_temp_coefficient(2)) == bytes((0x21, 0x06, 0x20)))
rejects('set_tc_range', lambda: full.set_temp_coefficient(4))

check_true('invert_on', sent(lambda: full.set_invert(True)) == b'\x0D')
check_true('all_on_wins_over_invert', sent(lambda: full.set_all_on(True)) == b'\x09')
check_true('invert_while_all_on_cached', sent(lambda: full.set_invert(True)) == b'')
check_true('display_off_blank', sent(lambda: full.set_display(False)) == b'\x08')
check_true('invert_while_off_cached', sent(lambda: full.set_invert(False)) == b'')
check_true('all_on_while_off_cached', sent(lambda: full.set_all_on(True)) == b'')
check_true('display_on_restores_all_on', sent(lambda: full.set_display(True)) == b'\x09')
full.set_invert(True)
check_true('all_on_off_restores_inverse', sent(lambda: full.set_all_on(False)) == b'\x0D')
check_true('invert_off', sent(lambda: full.set_invert(False)) == b'\x0C')

full.fill(True)
n0 = len(fc.events)
full.sleep()
check_true('sleep_commands', cmds(fc, n0) == bytes((0x08, 0x40, 0x80, 0x24)))
check_true('sleep_blanks_ram', joined(fc, n0) == bytes(504))
check_true('sleep_keeps_framebuffer', full.get_pixel(0, 0))
n0 = len(fc.events)
full.wake()
check_true('wake_commands', cmds(fc, n0) == bytes((0x20, 0x40, 0x80, 0x0C)))
check_true('wake_rewrites_ram', joined(fc, n0) == bytes([0xFF]) * 504)

full.set_contrast(10)
full.set_invert(True)
n0 = len(fc.events)
full.refresh()
check_true('refresh_reset_first', fc.events[n0] == ('reset',))
check_true('refresh_commands', cmds(fc, n0) == bytes((0x21, 0x06, 0x14, 0x8A, 0x20, 0x40, 0x80, 0x0D)))
check_true('refresh_picture', joined(fc, n0) == bytes([0xFF]) * 504)
check_true('send_command_raw', sent(lambda: full.send_command(0x00, 0x00)) == b'\x00\x00')

n0 = len(fc.events)
full.show_page(2)
check_true('show_page_2', cmds(fc, n0) == bytes((0x42, 0x80)) and len(joined(fc, n0)) == 84)
n0 = len(fc.events)
full.show_page(6)
full.show_page(-1)
check_true('show_page_out_of_range_ignored', len(fc.events) == n0)

# ---- framebuffer drawing ------------------------------------------------------------
full.fill(False)
check_true('fill_off', not full.get_pixel(0, 0) and not full.get_pixel(83, 47))
full.draw_line(0, 0, 9, 9)
check_true('draw_line_diagonal', full.get_pixel(5, 5) and not full.get_pixel(5, 6))
full.fill(False)
full.draw_rect(10, 20, 3, 3, True, True)
check_true('draw_rect_filled', full.get_pixel(12, 22) and not full.get_pixel(13, 22))
full.fill(False)
full.blit(4, 8, bytes((0xFF, 0x01)))
check_true('blit', full.get_pixel(4, 15) and full.get_pixel(5, 8) and not full.get_pixel(5, 9))
rejects('blit_unaligned', lambda: full.blit(0, 3, b'\x01'))
check_true('get_pixel_out_of_range', not full.get_pixel(84, 0))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
