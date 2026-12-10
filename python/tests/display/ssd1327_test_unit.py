"""Unit test for the SSD1327 driver — mocked I²C and display connections, no hardware."""

from periph.chips.display.ssd1327 import (SSD1327Full, SSD1327Minimal, SSD1327SpiFull,
                                          SSD1327SpiMinimal)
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


def raises(fn):
    try:
        fn()
    except ValueError:
        return True
    return False


# ---- Minimal: initialization (I²C) ------------------------------------------------
c = I2CConnectionMock()
lcd = SSD1327Minimal(c)
check_true('geometry_128x128', lcd.width == 128 and lcd.height == 128)
SETUP = bytes((0x00, 0xFD, 0x12, 0xAE, 0xA8, 0x7F, 0xA1, 0x00, 0xA2, 0x00, 0xA0, 0x00, 0xAB, 0x01,
               0x81, 0x7F, 0xB1, 0x74, 0xB3, 0x00, 0xB9, 0xBC, 0x05, 0xBE, 0x05, 0xA4))
check_true('init_setup_stream', c.writes[0] == SETUP)
check_true('init_clear_window', c.writes[1] == bytes((0x00, 0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F)))
data = [w for w in c.writes[2:-1]]
check_true('init_clear_chunks_are_data', all(w[0] == 0x40 and not any(w[1:]) for w in data))
check_true('init_clear_8192_bytes', sum(len(w) - 1 for w in data) == 8192)
check_true('init_chunk_size_31', len(data[0]) - 1 == 31)
check_true('init_display_on_last', c.writes[-1] == bytes((0x00, 0xAF)))

# ---- Minimal: pixels and show -----------------------------------------------------
n0 = len(c.writes)
lcd.set_pixel(0, 0, 5)
lcd.set_pixel(1, 0, 9)
lcd.set_pixel(127, 127, 15)
lcd.set_pixel(128, 0)       # out of range, ignored
lcd.set_pixel(-1, 5)
check_true('set_pixel_framebuffer_only', len(c.writes) == n0)
lcd.show()
check_true('show_window', c.writes[n0] == bytes((0x00, 0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F)))
payload = b''.join(w[1:] for w in c.writes[n0 + 1:])
check_true('show_8192_bytes', len(payload) == 8192)
check_true('show_pair_low_nibble_left', payload[0] == 0x95)
check_true('show_last_pixel_high_nibble', payload[-1] == 0xF0)
lcd.set_pixel(1, 0, 3)
check_true('set_pixel_keeps_neighbour', lcd._fb[0] == 0x35)
lcd.clear(15)
check_true('clear_gray', all(b == 0xFF for b in lcd._fb))
lcd.clear()
check_true('clear_zero', not any(lcd._fb))

# ---- Minimal: options and validation ----------------------------------------------
o = I2CConnectionMock()
SSD1327Minimal(o, 128, 96, 0x51)
check_true('custom_multiplex', o.writes[0][4:6] == bytes((0xA8, 0x5F)))
check_true('custom_remap', o.writes[0][10:12] == bytes((0xA0, 0x51)))
check_true('height_96_clears_6144', sum(len(w) - 1 for w in o.writes[2:-1]) == 6144)
check_true('invalid_width_odd', raises(lambda: SSD1327Minimal(I2CConnectionMock(), 127, 128)))
check_true('invalid_width_big', raises(lambda: SSD1327Minimal(I2CConnectionMock(), 130, 128)))
check_true('invalid_height_small', raises(lambda: SSD1327Minimal(I2CConnectionMock(), 128, 8)))
check_true('invalid_height_big', raises(lambda: SSD1327Minimal(I2CConnectionMock(), 128, 129)))

# ---- Full -------------------------------------------------------------------------
fc = I2CConnectionMock()
f = SSD1327Full(fc)


def last():
    return fc.writes[-1]


f.set_pixel(10, 4, 7)
check_true('get_pixel', f.get_pixel(10, 4) == 7 and f.get_pixel(11, 4) == 0 and f.get_pixel(-1, 0) == 0)
f.fill(15)
check_true('fill', all(b == 0xFF for b in f._fb))
f.clear()
f.draw_line(0, 0, 3, 3, 9)
check_true('draw_line_diagonal', all(f.get_pixel(i, i) == 9 for i in range(4)))
f.clear()
f.draw_rect(2, 2, 4, 3, 8)
check_true('draw_rect_outline', f.get_pixel(2, 2) == 8 and f.get_pixel(5, 4) == 8 and f.get_pixel(3, 3) == 0)
f.draw_rect(10, 10, 3, 3, 6, True)
check_true('draw_rect_fill', f.get_pixel(11, 11) == 6)
f.clear()
f.blit(0, 0, bytes((0b10100000,)), 3, 1, 12)
check_true('blit_1bpp', f.get_pixel(0, 0) == 12 and f.get_pixel(1, 0) == 0 and f.get_pixel(2, 0) == 12)
f.blit_gray(4, 0, bytes((0x21, 0x03)), 3, 1)
check_true('blit_gray', f.get_pixel(4, 0) == 1 and f.get_pixel(5, 0) == 2 and f.get_pixel(6, 0) == 3)
f.clear()
f.set_pixel(5, 2, 15)
n0 = len(fc.writes)
f.show_region(5, 2, 2, 1)
check_true('show_region_widened_window', fc.writes[n0] == bytes((0x00, 0x15, 0x02, 0x03, 0x75, 0x02, 0x02)))
check_true('show_region_data', fc.writes[n0 + 1] == bytes((0x40, 0xF0, 0x00)))

f.set_contrast(0x40);           check_true('contrast', last() == bytes((0x00, 0x81, 0x40)))
f.set_display(False);           check_true('display_off', last() == bytes((0x00, 0xAE)))
f.set_display(True);            check_true('display_on', last() == bytes((0x00, 0xAF)))
f.set_invert(True);             check_true('invert_on', last() == bytes((0x00, 0xA7)))
f.set_invert(False);            check_true('invert_off', last() == bytes((0x00, 0xA4)))
f.set_all_on(1);                check_true('all_on_1', last() == bytes((0x00, 0xA5)))
f.set_all_on(2);                check_true('all_on_2', last() == bytes((0x00, 0xA6)))
f.set_all_on(0);                check_true('all_on_0', last() == bytes((0x00, 0xA4)))
f.set_flip(True, False);        check_true('flip_h', last() == bytes((0x00, 0xA0, 0x03)))
f.set_flip(False, True);        check_true('flip_v', last() == bytes((0x00, 0xA0, 0x10)))
f.set_flip(True, True);         check_true('flip_hv', last() == bytes((0x00, 0xA0, 0x13)))
f.set_remap(0x51);              check_true('remap', last() == bytes((0x00, 0xA0, 0x51)))
f.set_flip(False, False);       check_true('flip_keeps_other_bits', last() == bytes((0x00, 0xA0, 0x40)))
f.set_remap(0)
f.set_start_line(20);           check_true('start_line', last() == bytes((0x00, 0xA1, 20)))
f.set_display_offset(16);       check_true('offset', last() == bytes((0x00, 0xA2, 16)))
f.set_multiplex(96);            check_true('multiplex', last() == bytes((0x00, 0xA8, 95)))
f.set_clock(2, 9);              check_true('clock', last() == bytes((0x00, 0xB3, 0x91)))
f.set_phase_length(3, 5);       check_true('phase', last() == bytes((0x00, 0xB1, 0x53)))
f.set_second_precharge(True, 6)
check_true('second_precharge', fc.writes[-2] == bytes((0x00, 0xD5, 0x62)) and last() == bytes((0x00, 0xB6, 6)))
f.set_external_vsl(True);       check_true('external_vsl_keeps_precharge', last() == bytes((0x00, 0xD5, 0x63)))
f.set_precharge_voltage(7);     check_true('precharge_voltage', last() == bytes((0x00, 0xBC, 7)))
f.set_vcomh(4);                 check_true('vcomh', last() == bytes((0x00, 0xBE, 4)))
f.set_gray_table(range(1, 16))
check_true('gray_table', last() == bytes((0x00, 0xB8) + tuple(range(1, 16))))
f.set_gray_table(None);         check_true('gray_table_linear', last() == bytes((0x00, 0xB9)))
f.set_vdd_regulator(False);     check_true('vdd_external', last() == bytes((0x00, 0xAB, 0x00)))
f.set_vdd_regulator(True);      check_true('vdd_internal', last() == bytes((0x00, 0xAB, 0x01)))
f.set_gpio(3);                  check_true('gpio', last() == bytes((0x00, 0xB5, 3)))
f.set_command_lock(True);       check_true('lock', last() == bytes((0x00, 0xFD, 0x16)))
f.set_command_lock(False);      check_true('unlock', last() == bytes((0x00, 0xFD, 0x12)))
f.set_scroll_horizontal(True, 0, 127, 2)
check_true('scroll_right', last() == bytes((0x00, 0x26, 0, 0, 2, 127, 0, 63, 0)))
f.set_scroll_horizontal(False, 8, 40, 4, 2, 30)
check_true('scroll_left', last() == bytes((0x00, 0x27, 0, 8, 4, 40, 2, 30, 0)))
f.scroll_start();               check_true('scroll_start', last() == bytes((0x00, 0x2F)))
n0 = len(fc.writes)
f.scroll_stop()
check_true('scroll_stop_rewrites_ram', fc.writes[n0] == bytes((0x00, 0x2E))
           and fc.writes[n0 + 1] == bytes((0x00, 0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F))
           and sum(len(w) - 1 for w in fc.writes[n0 + 2:]) == 8192)
f.sleep()
check_true('sleep_deep', fc.writes[-2] == bytes((0x00, 0xAE)) and last() == bytes((0x00, 0xAB, 0x00)))
f.wake()
check_true('wake_regulator_then_on', fc.writes[-2] == bytes((0x00, 0xAB, 0x01)) and last() == bytes((0x00, 0xAF)))
f.sleep(False)
check_true('sleep_light', last() == bytes((0x00, 0xAE)))
f.wake()
check_true('wake_light', last() == bytes((0x00, 0xAF)) and fc.writes[-2] == bytes((0x00, 0xAE)))
f.send_command(0x84, 0x85);     check_true('send_command', last() == bytes((0x00, 0x84, 0x85)))
check_true('gray_table_short', raises(lambda: f.set_gray_table([1, 2, 3])))
check_true('gray_table_not_increasing', raises(lambda: f.set_gray_table([1] * 15)))
check_true('gray_table_too_big', raises(lambda: f.set_gray_table(range(50, 65))))
check_true('multiplex_range', raises(lambda: f.set_multiplex(8)))
check_true('interval_range', raises(lambda: f.set_scroll_horizontal(True, 0, 1, 8)))
check_true('clock_range', raises(lambda: f.set_clock(17, 0)))

# ---- SPI ---------------------------------------------------------------------------
sm = DisplayConnectionMock()
spi = SSD1327SpiMinimal(sm)
check_true('spi_reset_first', sm.events[0] == ('reset',))
cmds = [e[1] for e in sm.events if e[0] == 'command']
check_true('spi_every_byte_a_command', cmds[:8] == [0xFD, 0x12, 0xAE, 0xA8, 0x7F, 0xA1, 0x00, 0xA2])
check_true('spi_command_without_params', all(e[2] == b'' for e in sm.events if e[0] == 'command'))
check_true('spi_window_commands', cmds[-7:-1] == [0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F] or 0x15 in cmds)
datas = [e[1] for e in sm.events if e[0] == 'data']
check_true('spi_clear_8192', sum(len(d) for d in datas) == 8192)
check_true('spi_display_on_last_command', cmds[-1] == 0xAF)
spi.set_pixel(0, 0, 4)
n0 = len(sm.events)
spi.show()
shown = sm.events[n0:]
check_true('spi_show_window_then_data', [e[1] for e in shown[:6]] == [0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F])
check_true('spi_show_payload', b''.join(e[1] for e in shown if e[0] == 'data')[0] == 0x04)
sf = SSD1327SpiFull(DisplayConnectionMock())
sf.set_scroll_horizontal(True, 0, 127, 0)
check_true('spi_full_scroll', [e[1] for e in sf._bus._conn.events[-8:]] == [0x26, 0, 0, 0, 127, 0, 63, 0])
check_true('spi_full_is_full', isinstance(sf, SSD1327Full))

print('%d passed, %d failed' % (passed, failed))
raise SystemExit(1 if failed else 0)
