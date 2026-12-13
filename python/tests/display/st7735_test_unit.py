"""Unit test for the ST7735 driver and the MIPI DCS TFT base — mocked connection, no hardware."""

from array import array

from periph.chips.display.st7735 import ST7735Full, ST7735Minimal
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
d = ST7735Minimal(conn)
s = stream(conn)
check_true('init head', s[:10] == [
    ('bl', False), 'R', ('d', 120), (0x01, b''), ('d', 120), (0x11, b''), ('d', 120),
    (0x3A, b'\x55'), (0x36, b'\x08'), (0x20, b'')])
check_true('init vendor commands', [e[0] for e in s[10:22]]
           == [0xB1, 0xB2, 0xB3, 0xB4, 0xC0, 0xC1, 0xC2, 0xC3, 0xC4, 0xC5, 0xE0, 0xE1]
           and s[14] == (0xC0, b'\xa2\x02\x84') and len(s[20][1]) == 16 and len(s[21][1]) == 16)
check_true('init clears the panel', s[22] == (0x13, b'') and s[23:26] == window(2, 129, 1, 160) + [('W', 0x2C)]
           and data_bytes(s) == bytes(128 * 160 * 2))
check_true('init ends with display on and backlight', s[-3:] == ['E', (0x29, b''), ('bl', True)])
check_true('default geometry', d.width == 128 and d.height == 160)

conn = DisplayConnectionMock()
ST7735Minimal(conn, rotation=1, invert=True, bgr=False)
s = stream(conn)
check_true('rotation, RGB and inversion', (0x36, b'\x60') in s and (0x21, b'') in s)

# --- panel presets and offset table ---------------------------------------
def offsets(panel=ST7735Full.GREEN_128X160, **kwargs):
    """(width, height, column offset, row offset) for the four rotations."""
    conn = DisplayConnectionMock()
    d = ST7735Full(conn, panel, **kwargs)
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


check_true('green 128x160', offsets() == [(128, 160, 2, 1), (160, 128, 1, 2), (128, 160, 2, 1), (160, 128, 1, 2)])
check_true('red 128x160', offsets(ST7735Full.RED_128X160)[0] == (128, 160, 0, 0))
check_true('black 128x160', offsets(ST7735Full.BLACK_128X160)[2] == (128, 160, 0, 0))
check_true('green 128x128', offsets(ST7735Full.GREEN_128X128) == [
    (128, 128, 2, 1), (128, 128, 1, 2), (128, 128, 2, 3), (128, 128, 3, 2)])
check_true('mini 80x160', offsets(ST7735Full.MINI_80X160)[0] == (80, 160, 24, 0))
check_true('mini 80x160 ips', offsets(ST7735Full.MINI_80X160_IPS) == [
    (80, 160, 26, 1), (160, 80, 1, 26), (80, 160, 26, 1), (160, 80, 1, 26)])
check_true('custom size is centred', offsets(width=100, height=100)[0] == (100, 100, 16, 31))
check_true('explicit offsets', offsets(x_offset=0, y_offset=0)[2] == (128, 160, 4, 2))

for panel, bgr, invert in ((ST7735Minimal.RED_128X160, True, False), (ST7735Minimal.BLACK_128X160, False, False),
                           (ST7735Minimal.MINI_80X160_IPS, True, True), (ST7735Minimal.MINI_80X160, False, False)):
    conn = DisplayConnectionMock()
    ST7735Minimal(conn, panel)
    s = stream(conn)
    check_true('%s colour order and inversion' % panel,
               (0x36, b'\x08' if bgr else b'\x00') in s and (0x21 if invert else 0x20, b'') in s)

conn = DisplayConnectionMock()
d = ST7735Full(conn)
n = len(conn.events)
d.set_rotation(2)
d.set_color_order(False)
d.set_rotation(3)
check_true('MADCTL values', stream(conn, n) == [(0x36, b'\xc8'), (0x36, b'\xc0'), (0x36, b'\xa0')])

for kwargs in ({'width': 133}, {'height': 163}, {'width': 0}, {'x_offset': 5}, {'y_offset': -1}):
    check_true('%s rejected' % (kwargs,), raises(lambda: ST7735Minimal(DisplayConnectionMock(), **kwargs)))
check_true('unknown preset rejected', raises(lambda: ST7735Minimal(DisplayConnectionMock(), 'blue')))
check_true('rotation 4 rejected', raises(lambda: ST7735Minimal(DisplayConnectionMock(), rotation=4)))

# --- drawing and clipping -------------------------------------------------
conn = DisplayConnectionMock()
d = ST7735Full(conn, ST7735Full.MINI_80X160_IPS)


def drawn(fn):
    n = len(conn.events)
    fn()
    return stream(conn, n)


check_true('fill_rect wire bytes', drawn(lambda: d.fill_rect(1, 2, 3, 2, 0x1234))
           == window(27, 29, 3, 4) + [('W', 0x2C), ('D', b'\x12\x34' * 6), 'E'])
check_true('fill_rect clipped', drawn(lambda: d.fill_rect(-5, -5, 7, 7, 0))[:2] == window(26, 27, 1, 2))
check_true('fill_rect off screen sends nothing', drawn(lambda: d.fill_rect(80, 0, 5, 5, 0)) == []
           and drawn(lambda: d.fill_rect(0, 0, 0, 5, 0)) == [])
check_true('draw_pixel', drawn(lambda: d.draw_pixel(0, 0, 0xF800))
           == window(26, 26, 1, 1) + [('W', 0x2C), ('D', b'\xf8\x00'), 'E'])
check_true('draw_pixel outside ignored', drawn(lambda: d.draw_pixel(-1, 0, 1)) == []
           and drawn(lambda: d.draw_pixel(0, 160, 1)) == [])
check_true('color565', d.color565(255, 0, 0) == 0xF800 and d.color565(0, 255, 0) == 0x07E0
           and d.color565(0, 0, 255) == 0x001F and d.color565(255, 255, 255) == 0xFFFF)

# --- blit -----------------------------------------------------------------
bitmap = bytes(range(24))       # 4 x 3 pixels
s = drawn(lambda: d.blit(10, 20, 4, 3, bitmap))
check_true('blit', s == window(36, 39, 21, 23) + [('W', 0x2C), ('D', bitmap), 'E'])
s = drawn(lambda: d.blit(78, -1, 4, 3, bitmap))
check_true('blit clipped rows', s == window(104, 105, 1, 2)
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
check_true('hline one window', s[:2] == window(26, 35, 1, 1))
s = drawn(lambda: d.draw_vline(0, 0, 10, 0))
check_true('vline one window', s[:2] == window(26, 26, 1, 10))
check_true('horizontal line is one window', drawn(lambda: d.draw_line(9, 5, 0, 5, 1))[:2] == window(26, 35, 6, 6)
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
check_true('begin/write/end', s == window(27, 28, 2, 3)
           + [('W', 0x2C), ('D', b'\x00\x01\x00\x02'), ('D', b'\x00\x03\x00\x04'), 'E'])
for bad in ((-1, 0, 2, 2), (0, 0, 81, 1), (0, 159, 1, 2), (0, 0, 0, 1)):
    check_true('begin_pixels %s rejected' % (bad,), raises(lambda: d.begin_pixels(*bad)))

# --- scroll and partial ---------------------------------------------------
conn = DisplayConnectionMock()
d = ST7735Full(conn)
check_true('scroll area', drawn(lambda: d.set_scroll_area(10, 30))
           == [(0x33, b'\x00\x0b\x00\x78\x00\x1f')])     # TFA 11, VSA 120, BFA 31
check_true('scroll', drawn(lambda: d.scroll(5)) == [(0x37, b'\x00\x10')])
check_true('scroll wraps', drawn(lambda: d.scroll(125)) == [(0x37, b'\x00\x10')]
           and drawn(lambda: d.scroll(-1)) == [(0x37, b'\x00\x82')])
check_true('scroll_off', drawn(d.scroll_off) == [(0x13, b''), (0x37, b'\x00\x00')])
check_true('partial', drawn(lambda: d.set_partial_area(0, 99))
           == [(0x30, b'\x00\x01\x00\x64'), (0x12, b'')])
check_true('partial_off', drawn(d.partial_off) == [(0x13, b'')])
check_true('scroll area too large rejected', raises(lambda: d.set_scroll_area(100, 60)))
check_true('partial rows rejected', raises(lambda: d.set_partial_area(0, 160))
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
check_true('sleep', drawn(d.sleep) == [('bl', False), (0x28, b''), (0x10, b''), ('d', 120)])
check_true('wake', drawn(d.wake) == [(0x11, b''), ('d', 120), (0x29, b''), ('bl', True)])
check_true('display on/off', drawn(d.display_off) == [(0x28, b'')] and drawn(d.display_on) == [(0x29, b'')])
check_true('raw command', drawn(lambda: d.send_command(0xAB, [1, 2])) == [(0xAB, b'\x01\x02')])
check_true('read_id needs half duplex', raises(d.read_id, RuntimeError))
rconn = DisplayConnectionMock(WireMode.HALF_DUPLEX_PIN)
rd = ST7735Full(rconn)
rconn.queue_read(b'\x7c\x89\xf0')
n = len(rconn.events)
check_true('read_id', rd.read_id() == (0x7C, 0x89, 0xF0)
           and [c for c, _ in rconn.commands[-3:]] == [0xDA, 0xDB, 0xDC])

# --- ST7735 settings ------------------------------------------------------
check_true('frame rate', drawn(lambda: d.set_frame_rate(1)) == [(0xB1, b'\x01\x2c\x2d')]
           and drawn(lambda: d.set_frame_rate(15, 1, 63)) == [(0xB1, b'\x0f\x01\x3f')])
check_true('inversion control', drawn(lambda: d.set_inversion_control(True, True, True)) == [(0xB4, b'\x07')]
           and drawn(lambda: d.set_inversion_control(False, True, False)) == [(0xB4, b'\x02')])
check_true('power control', drawn(lambda: d.set_power_control(5, 2, 2)) == [(0xC0, b'\xa2\x02\x84')])
check_true('gate voltage', drawn(lambda: d.set_gate_voltage(3, 1, 1)) == [(0xC1, b'\xc5')])
check_true('vcom', drawn(lambda: d.set_vcom(14)) == [(0xC5, b'\x0e')])
table = bytes(range(16))
check_true('gamma table', drawn(lambda: d.set_gamma_table(table, table)) == [(0xE0, table), (0xE1, table)])
n = len(conn.events)
for label, fn in (('rtna', lambda: d.set_frame_rate(16)), ('front', lambda: d.set_frame_rate(1, 0, 1)),
                  ('back', lambda: d.set_frame_rate(1, 1, 64)), ('avdd', lambda: d.set_power_control(8, 0, 0)),
                  ('vrh', lambda: d.set_power_control(0, 32, 0)), ('vgh', lambda: d.set_gate_voltage(0, 0, 3)),
                  ('vgl', lambda: d.set_gate_voltage(0, 4, 0)), ('vcom', lambda: d.set_vcom(64)),
                  ('gamma table', lambda: d.set_gamma_table(table[:15], table))):
    check_true('%s out of range rejected' % label, raises(fn))
check_true('rejected calls send nothing', len(conn.events) == n)

print('%d passed, %d failed' % (passed, failed))
raise SystemExit(1 if failed else 0)
