"""Unit test for the ST7789 driver and the MIPI DCS TFT base — mocked connection, no hardware."""

from array import array

from periph.chips.display.st7789 import ST7789Full, ST7789Minimal
from periph.connection.display_mock import DisplayConnectionMock
from periph.connection.display_base import WireMode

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


def raises(fn, error=ValueError):
    try:
        fn()
    except error:
        return True
    return False


def stream(conn, start=0):
    """Events in compact form: (cmd, params), ('W', cmd), ('D', bytes), 'E', ('d', ms), 'R', ('bl', on)."""
    out = []
    for e in conn.events[start:]:
        if e[0] == 'command':
            out.append((e[1], e[2]))
        elif e[0] == 'begin_write':
            out.append(('W', e[1]))
        elif e[0] == 'data':
            out.append(('D', e[1]))
        elif e[0] == 'end_write':
            out.append('E')
        elif e[0] == 'delay':
            out.append(('d', e[1]))
        elif e[0] == 'reset':
            out.append('R')
        elif e[0] == 'backlight':
            out.append(('bl', e[1]))
    return out


def window(x0, x1, y0, y1):
    return [(0x2A, bytes((x0 >> 8, x0 & 0xFF, x1 >> 8, x1 & 0xFF))),
            (0x2B, bytes((y0 >> 8, y0 & 0xFF, y1 >> 8, y1 & 0xFF)))]


def data_bytes(events):
    return b''.join(e[1] for e in events if isinstance(e, tuple) and e[0] == 'D')


# --- initialisation -------------------------------------------------------
conn = DisplayConnectionMock()
d = ST7789Minimal(conn)
s = stream(conn)
check_true('init head', s[:11] == [
    ('bl', False), 'R', ('d', 120), (0x01, b''), ('d', 120), (0x11, b''), ('d', 120),
    (0x3A, b'\x55'), (0x36, b'\x00'), (0x21, b''), (0x13, b'')])
check_true('init clears the panel', s[11:14] == window(0, 239, 0, 319) + [('W', 0x2C)]
           and data_bytes(s) == bytes(240 * 320 * 2))
check_true('init ends with display on and backlight', s[-3:] == ['E', (0x29, b''), ('bl', True)])
check_true('default geometry', d.width == 240 and d.height == 320)

conn = DisplayConnectionMock()
ST7789Minimal(conn, rotation=1, invert=False, bgr=True)
s = stream(conn)
check_true('rotation, BGR and no inversion', (0x36, b'\x68') in s and (0x20, b'') in s)

# --- offset table ---------------------------------------------------------
def offsets(width, height, **kwargs):
    """(width, height, column offset, row offset) for the four rotations."""
    conn = DisplayConnectionMock()
    d = ST7789Full(conn, width, height, **kwargs)
    result = []
    for r in range(4):
        d.set_rotation(r)
        n = len(conn.events)
        d.fill_rect(0, 0, 1, 1, 0)
        s = stream(conn, n)
        col = (s[0][1][0] << 8) | s[0][1][1]
        row = (s[1][1][0] << 8) | s[1][1][1]
        result.append((d.width, d.height, col, row))
    return result


check_true('offsets 135 x 240', offsets(135, 240) == [
    (135, 240, 52, 40), (240, 135, 40, 53), (135, 240, 53, 40), (240, 135, 40, 52)])
check_true('offsets 240 x 240', offsets(240, 240) == [
    (240, 240, 0, 0), (240, 240, 0, 0), (240, 240, 0, 80), (240, 240, 80, 0)])
check_true('offsets 240 x 280', offsets(240, 280)[0] == (240, 280, 0, 20))
check_true('offsets 170 x 320', offsets(170, 320)[0] == (170, 320, 35, 0))
check_true('offsets 172 x 320', offsets(172, 320)[0] == (172, 320, 34, 0))
check_true('explicit offsets', offsets(128, 160, x_offset=2, y_offset=1)[2] == (128, 160, 110, 159))

conn = DisplayConnectionMock()
d = ST7789Full(conn)
n = len(conn.events)
d.set_rotation(2)
d.set_color_order(True)
d.set_rotation(3)
check_true('MADCTL values', stream(conn, n) == [(0x36, b'\xc0'), (0x36, b'\xc8'), (0x36, b'\xa8')])

for args in ((241, 320), (240, 321), (0, 10), (240, 320, 1, 0), (135, 240, -1, 0)):
    check_true('size %s rejected' % (args,), raises(lambda: ST7789Minimal(DisplayConnectionMock(), *args)))
check_true('rotation 4 rejected', raises(lambda: ST7789Minimal(DisplayConnectionMock(), rotation=4)))

# --- drawing and clipping -------------------------------------------------
conn = DisplayConnectionMock()
d = ST7789Full(conn, 135, 240)


def drawn(fn):
    n = len(conn.events)
    fn()
    return stream(conn, n)


check_true('fill_rect wire bytes', drawn(lambda: d.fill_rect(1, 2, 3, 2, 0x1234))
           == window(53, 55, 42, 43) + [('W', 0x2C), ('D', b'\x12\x34' * 6), 'E'])
check_true('fill_rect clipped', drawn(lambda: d.fill_rect(-5, -5, 7, 7, 0))[:2] == window(52, 53, 40, 41))
check_true('fill_rect off screen sends nothing', drawn(lambda: d.fill_rect(135, 0, 5, 5, 0)) == []
           and drawn(lambda: d.fill_rect(0, 0, 0, 5, 0)) == [])
check_true('draw_pixel', drawn(lambda: d.draw_pixel(0, 0, 0xF800))
           == window(52, 52, 40, 40) + [('W', 0x2C), ('D', b'\xf8\x00'), 'E'])
check_true('draw_pixel outside ignored', drawn(lambda: d.draw_pixel(-1, 0, 1)) == []
           and drawn(lambda: d.draw_pixel(0, 240, 1)) == [])
check_true('color565', d.color565(255, 0, 0) == 0xF800 and d.color565(0, 255, 0) == 0x07E0
           and d.color565(0, 0, 255) == 0x001F and d.color565(255, 255, 255) == 0xFFFF)

# --- blit -----------------------------------------------------------------
bitmap = bytes(range(24))       # 4 x 3 pixels
s = drawn(lambda: d.blit(10, 20, 4, 3, bitmap))
check_true('blit', s == window(62, 65, 60, 62) + [('W', 0x2C), ('D', bitmap), 'E'])
s = drawn(lambda: d.blit(133, -1, 4, 3, bitmap))
check_true('blit clipped rows', s == window(185, 186, 40, 41)
           + [('W', 0x2C), ('D', bitmap[8:12]), ('D', bitmap[16:20]), 'E'])
s = drawn(lambda: d.blit(-2, 0, 4, 3, bitmap))
check_true('blit clipped left', data_bytes(s) == bitmap[4:8] + bitmap[12:16] + bitmap[20:24])
words = array('H', [0x0001 + i for i in range(12)])
s = drawn(lambda: d.blit(0, 0, 4, 3, words))
check_true('blit 16-bit values', data_bytes(s) == b''.join(bytes((0, 1 + i)) for i in range(12)))
s = drawn(lambda: d.blit(0, 0, 1, 1, b'\x34\x12', little_endian=True))
check_true('blit little endian', data_bytes(s) == b'\x12\x34')
check_true('blit off screen', drawn(lambda: d.blit(200, 0, 4, 3, bitmap)) == [])
check_true('blit short data rejected', raises(lambda: d.blit(0, 0, 4, 3, bitmap[:-2])))

# --- shapes ---------------------------------------------------------------
s = drawn(lambda: d.draw_hline(0, 0, 10, 0))
check_true('hline one window', s[:2] == window(52, 61, 40, 40))
s = drawn(lambda: d.draw_vline(0, 0, 10, 0))
check_true('vline one window', s[:2] == window(52, 52, 40, 49))
check_true('horizontal line is one window', drawn(lambda: d.draw_line(9, 5, 0, 5, 1))[:2] == window(52, 61, 45, 45)
           and len(drawn(lambda: d.draw_line(0, 5, 9, 5, 1))) == 5)
check_true('vertical line is one window', len(drawn(lambda: d.draw_line(3, 0, 3, 9, 1))) == 5)
s = drawn(lambda: d.draw_line(0, 0, 3, 3, 1))
check_true('diagonal is one window per pixel', len(s) == 20 and data_bytes(s) == b'\x00\x01' * 4)
s = drawn(lambda: d.draw_line(0, 0, 5, 1, 1))
check_true('shallow line runs', len(s) == 10 and data_bytes(s) == b'\x00\x01' * 6)
s = drawn(lambda: d.draw_rect(0, 0, 4, 3, 1))
check_true('rect outline', data_bytes(s) == b'\x00\x01' * 10)
s = drawn(lambda: d.draw_rect(0, 0, 4, 3, 1, True))
check_true('rect filled', data_bytes(s) == b'\x00\x01' * 12)

# --- pixel streaming ------------------------------------------------------
s = drawn(lambda: (d.begin_pixels(1, 1, 2, 2), d.write_pixels(b'\x00\x01\x00\x02'),
                   d.write_pixels(array('H', [3, 4])), d.end_pixels()))
check_true('begin/write/end', s == window(53, 54, 41, 42)
           + [('W', 0x2C), ('D', b'\x00\x01\x00\x02'), ('D', b'\x00\x03\x00\x04'), 'E'])
for bad in ((-1, 0, 2, 2), (0, 0, 136, 1), (0, 239, 1, 2), (0, 0, 0, 1)):
    check_true('begin_pixels %s rejected' % (bad,), raises(lambda: d.begin_pixels(*bad)))

# --- scroll and partial ---------------------------------------------------
conn = DisplayConnectionMock()
d = ST7789Full(conn, 240, 280)
check_true('scroll area', drawn(lambda: d.set_scroll_area(10, 30))
           == [(0x33, b'\x00\x1e\x00\xf0\x00\x32')])     # TFA 30, VSA 240, BFA 50
check_true('scroll', drawn(lambda: d.scroll(5)) == [(0x37, b'\x00\x23')])
check_true('scroll wraps', drawn(lambda: d.scroll(245)) == [(0x37, b'\x00\x23')]
           and drawn(lambda: d.scroll(-1)) == [(0x37, b'\x01\x0d')])
check_true('scroll_off', drawn(d.scroll_off) == [(0x13, b''), (0x37, b'\x00\x00')])
check_true('partial', drawn(lambda: d.set_partial_area(0, 99))
           == [(0x30, b'\x00\x14\x00\x77'), (0x12, b'')])
check_true('partial_off', drawn(d.partial_off) == [(0x13, b'')])
check_true('scroll area too large rejected', raises(lambda: d.set_scroll_area(200, 80)))
check_true('partial rows rejected', raises(lambda: d.set_partial_area(0, 280))
           and raises(lambda: d.set_partial_area(5, 4)))
d.set_rotation(1)
check_true('scroll and partial need rotation 0', raises(lambda: d.set_scroll_area())
           and raises(lambda: d.scroll(1)) and raises(lambda: d.set_partial_area(0, 1)))
d.set_rotation(0)

# --- other generic operations ---------------------------------------------
check_true('inversion', drawn(lambda: d.set_inversion(False)) == [(0x20, b'')]
           and drawn(lambda: d.set_inversion(True)) == [(0x21, b'')])
check_true('idle', drawn(lambda: d.set_idle(True)) == [(0x39, b'')]
           and drawn(lambda: d.set_idle(False)) == [(0x38, b'')])
check_true('tearing', drawn(lambda: d.set_tearing(True)) == [(0x35, b'\x00')]
           and drawn(lambda: d.set_tearing(True, True)) == [(0x35, b'\x01')]
           and drawn(lambda: d.set_tearing(False)) == [(0x34, b'')])
check_true('gamma curve', drawn(lambda: d.set_gamma_curve(1)) == [(0x26, b'\x01')]
           and drawn(lambda: d.set_gamma_curve(4)) == [(0x26, b'\x08')]
           and raises(lambda: d.set_gamma_curve(0)) and raises(lambda: d.set_gamma_curve(5)))
check_true('sleep', drawn(d.sleep) == [('bl', False), (0x28, b''), (0x10, b''), ('d', 5)])
check_true('wake', drawn(d.wake) == [(0x11, b''), ('d', 120), (0x29, b''), ('bl', True)])
check_true('display on/off', drawn(d.display_off) == [(0x28, b'')] and drawn(d.display_on) == [(0x29, b'')])
check_true('raw command', drawn(lambda: d.send_command(0xAB, [1, 2])) == [(0xAB, b'\x01\x02')])
check_true('read_id needs half duplex', raises(d.read_id, RuntimeError))
rconn = DisplayConnectionMock(WireMode.HALF_DUPLEX_PIN)
rd = ST7789Full(rconn)
rconn.queue_read(b'\x85\x85\x52')
n = len(rconn.events)
check_true('read_id', rd.read_id() == (0x85, 0x85, 0x52)
           and [c for c, _ in rconn.commands[-3:]] == [0xDA, 0xDB, 0xDC])

# --- ST7789 settings ------------------------------------------------------
check_true('brightness', drawn(lambda: d.set_brightness(200)) == [(0x51, b'\xc8'), (0x53, b'\x24')])
check_true('content adaptive', drawn(lambda: d.set_content_adaptive(2)) == [(0x55, b'\x02')]
           and drawn(lambda: d.set_content_adaptive(3, 3)) == [(0x55, b'\xb3')]
           and drawn(lambda: d.set_content_adaptive(0, 0)) == [(0x55, b'\x80')])
check_true('frame rate', drawn(lambda: d.set_frame_rate(15)) == [(0xC6, b'\x0f')]
           and drawn(lambda: d.set_frame_rate(31, True)) == [(0xC6, b'\xff')])
check_true('porch', drawn(lambda: d.set_porch(12, 13)) == [(0xB2, b'\x0c\x0d\x00\x33\x33')])
check_true('gate voltage', drawn(lambda: d.set_gate_voltage(3, 5)) == [(0xB7, b'\x35')])
check_true('vcom', drawn(lambda: d.set_vcom(32)) == [(0xBB, b'\x20')])
check_true('vrh', drawn(lambda: d.set_vrh(11)) == [(0xC2, b'\x01\xff'), (0xC3, b'\x0b')])
check_true('vdv', drawn(lambda: d.set_vdv(32)) == [(0xC2, b'\x01\xff'), (0xC4, b'\x20')])
check_true('power control', drawn(lambda: d.set_power_control(2, 2, 1)) == [(0xD0, b'\xa4\xa1')])
table = bytes(range(14))
check_true('gamma table', drawn(lambda: d.set_gamma_table(table, table)) == [(0xE0, table), (0xE1, table)])
n = len(conn.events)
for label, fn in (('brightness', lambda: d.set_brightness(256)), ('mode', lambda: d.set_content_adaptive(4)),
                  ('enhancement', lambda: d.set_content_adaptive(1, 2)), ('rtn', lambda: d.set_frame_rate(32)),
                  ('porch', lambda: d.set_porch(0, 1)), ('porch front', lambda: d.set_porch(1, 128)),
                  ('gate', lambda: d.set_gate_voltage(8, 0)), ('vcom', lambda: d.set_vcom(64)),
                  ('vrh', lambda: d.set_vrh(40)), ('vdv', lambda: d.set_vdv(-1)),
                  ('power', lambda: d.set_power_control(3, 0, 0)),
                  ('gamma table', lambda: d.set_gamma_table(table[:13], table))):
    check_true('%s out of range rejected' % label, raises(fn))
check_true('rejected calls send nothing', len(conn.events) == n)

print('%d passed, %d failed' % (passed, failed))
raise SystemExit(1 if failed else 0)
