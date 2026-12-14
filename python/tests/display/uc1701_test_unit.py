"""Unit test for the UC1701 / NT7534 driver — mocked display connection, no hardware."""

from periph.chips.display.uc1701 import NT7534Full, NT7534Minimal, UC1701Full, UC1701Minimal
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


# ---- UC1701 Minimal ---------------------------------------------------------------
c = DisplayConnectionMock()
lcd = UC1701Minimal(c)
SETUP = bytes((0xAE, 0xA2, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0x27, 0x81, 16, 0xFA, 0x90))
check_true('uc_geometry_102x64', lcd.width == 102 and lcd.height == 64)
check_true('uc_reset_first', c.events[0] == ('reset',))
check_true('uc_setup_stream', cmds(c)[:12] == SETUP)
check_true('uc_power_sequence', cmds(c)[12:15] == bytes((0x2C, 0x2E, 0x2F)))
check_true('uc_clears_pages_0_to_8', len(datas(c)) == 9 and all(len(d) == 132 and not any(d) for d in datas(c)))
check_true('uc_display_on_last', cmds(c)[-1] == 0xAF)
check_true('uc_no_booster_command', 0xF8 not in cmds(c))
n0 = len(c.events)
lcd.set_pixel(101, 63)
lcd.show()
check_true('uc_show_column_0_reversed', cmds(c, n0)[:3] == bytes((0xB0, 0x10, 0x00)))
check_true('uc_show_8_pages_of_102', len(datas(c, n0)) == 8 and all(len(d) == 102 for d in datas(c, n0)))
check_true('uc_show_last_pixel', datas(c, n0)[7][101] == 0x80)

o = DisplayConnectionMock()
m = UC1701Minimal(o, 102, 64, 30, 9, 7, 16, False, True)
n0 = len(o.events)
m.show()
check_true('uc_12_oclock_column_30', cmds(o, n0)[:3] == bytes((0xB0, 0x11, 0x0E)))
for label, kwargs in (('uc_invalid_width', {'width': 133}), ('uc_invalid_height', {'height': 60}),
                      ('uc_invalid_offset', {'column_offset': 31}), ('uc_invalid_bias', {'bias': 8}),
                      ('uc_invalid_ratio', {'resistor_ratio': 8}), ('uc_invalid_contrast', {'contrast': 64}),
                      ('uc_vlcd_limit_7', {'contrast': 38}), ('uc_vlcd_limit_6', {'resistor_ratio': 6, 'contrast': 49}),
                      ('uc_vlcd_limit_5', {'resistor_ratio': 5, 'contrast': 63})):
    rejects(label, lambda: UC1701Minimal(DisplayConnectionMock(), **kwargs))
check_true('uc_ratio4_unlimited', UC1701Minimal(DisplayConnectionMock(), resistor_ratio=4, contrast=63) is not None)

# ---- UC1701 Full ------------------------------------------------------------------
fc = DisplayConnectionMock()
full = UC1701Full(fc)


def sent(action):
    start = len(fc.events)
    action()
    return cmds(fc, start)


check_true('uc_no_booster_method', not hasattr(full, 'set_booster') and not hasattr(full, 'set_regulation_ratio'))
check_true('uc_no_n_line', not hasattr(full, 'set_n_line') and not hasattr(full, 'set_high_power'))
check_true('uc_set_contrast_limit_ok', sent(lambda: full.set_contrast(37)) == bytes((0x81, 37)))
rejects('uc_set_contrast_over_limit', lambda: full.set_contrast(38))
check_true('uc_set_ratio_6', sent(lambda: full.set_resistor_ratio(6)) == b'\x26')
full.set_contrast(48)
rejects('uc_ratio_7_rejected_at_contrast_48', lambda: full.set_resistor_ratio(7))
check_true('uc_temp_005', sent(lambda: full.set_temp_compensation(-0.05)) == b'\xFA\x10')
check_true('uc_temp_011', sent(lambda: full.set_temp_compensation(-0.11)) == b'\xFA\x90')
rejects('uc_temp_invalid', lambda: full.set_temp_compensation(-0.1))
full.set_temp_compensation(-0.05)
check_true('uc_sleep', sent(full.sleep) == b'\xAE\xA5')
check_true('uc_wake', sent(full.wake) == b'\xA4\xAF')
stream = sent(full.refresh)
check_true('uc_refresh_settings', stream[:12] == bytes((0xE2, 0xA2, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0x26, 0x81, 48,
                                                        0xFA, 0x10)))
check_true('uc_refresh_power_and_display', stream[12] == 0x2F and stream[-1] == 0xAF)
flip = sent(lambda: full.set_flip(True, True))
check_true('uc_flip_180', flip[:5] == bytes((0xA0, 0xC8, 0xB0, 0x11, 0x0E)))
n0 = len(fc.events)
full.write_icons(bytes([0xFF] * 102))
check_true('uc_write_icons', cmds(fc, n0) == bytes((0xB8, 0x11, 0x0E)) and datas(fc, n0)[0] == bytes([1] * 102))
full.draw_rect(0, 0, 102, 64)
check_true('uc_draw_rect', full.get_pixel(101, 63) and not full.get_pixel(50, 30))

# ---- NT7534 -----------------------------------------------------------------------
c = DisplayConnectionMock()
nt = NT7534Minimal(c)
check_true('nt_geometry_128x64', nt.width == 128 and nt.height == 64)
check_true('nt_setup_stream', cmds(c)[:10] == bytes((0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0x24, 0x81, 32)))
check_true('nt_power_follows_volume', cmds(c)[10:13] == bytes((0x2C, 0x2E, 0x2F)))
check_true('nt_never_test_or_booster', 0xFA not in cmds(c) and 0xF8 not in cmds(c))
rejects('nt_invalid_ratio', lambda: NT7534Minimal(DisplayConnectionMock(), resistor_ratio=8))
check_true('nt_no_vlcd_limit', NT7534Minimal(DisplayConnectionMock(), resistor_ratio=7, contrast=63) is not None)

fc = DisplayConnectionMock()
full = NT7534Full(fc)
check_true('nt_no_temp_or_booster', not hasattr(full, 'set_temp_compensation') and not hasattr(full, 'set_booster'))
check_true('nt_n_line_on', sent(lambda: full.set_n_line(13)) == b'\x85\x0C')
rejects('nt_n_line_range', lambda: full.set_n_line(33))
check_true('nt_ratio', sent(lambda: full.set_resistor_ratio(5)) == b'\x25')
stream = sent(full.refresh)
check_true('nt_refresh', stream[:13] == bytes((0xE2, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0x25, 0x81, 32, 0x85, 12,
                                               0x2F)))
check_true('nt_refresh_never_fa', 0xFA not in stream)
check_true('nt_n_line_off', sent(lambda: full.set_n_line(0)) == b'\x84')

print('===DONE: {} passed, {} failed==='.format(passed, failed))
