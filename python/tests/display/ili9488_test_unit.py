"""Unit test for the ILI9488 driver and the MIPI DCS TFT base — mocked connection, no hardware."""

from array import array

from periph.chips.display.ili9488 import ILI9488Full, ILI9488Minimal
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
INIT = [
    (0xE0, bytes.fromhex('00030908160a3f784c090a08161a0f')),
    (0xE1, bytes.fromhex('001619030f05324546040e0d35370f')),
    (0xC0, b'\x17\x15'), (0xC1, b'\x41'), (0xC5, b'\x00\x12\x80'), (0xB0, b'\x00'),
    (0xB1, b'\xa0'), (0xB4, b'\x02'), (0xB6, b'\x02\x02\x3b'), (0xB7, b'\xc6'),
    (0xF7, b'\xa9\x51\x2c\x82')]
conn = DisplayConnectionMock()
d = ILI9488Minimal(conn)
s = stream(conn)
check_true('init head', s[:10] == [
    ('bl', False), 'R', ('d', 120), (0x01, b''), ('d', 120), (0x11, b''), ('d', 120),
    (0x3A, b'\x66'), (0x36, b'\x48'), (0x20, b'')])
n = len(INIT)
check_true('init vendor commands', s[10:10 + n] == INIT and s[10 + n] == (0x13, b''))
check_true('init clears the panel in 18-bit', s[11 + n:14 + n] == window(0, 319, 0, 479) + [('W', 0x2C)]
           and data_bytes(s[11 + n:]) == bytes(320 * 480 * 3))
check_true('init ends with display on and backlight', s[-3:] == ['E', (0x29, b''), ('bl', True)])
check_true('no GAMSET', not any(isinstance(e, tuple) and e[0] == 0x26 for e in s))
check_true('default geometry', d.width == 320 and d.height == 480)


def madctl(make):
    conn = DisplayConnectionMock()
    d = make(conn)
    n = len(conn.events)
    for r in range(4):
        d.set_rotation(r)
    return [e[1][0] for e in stream(conn, n)]


# --- mirror_x in the base -------------------------------------------------
check_true('MADCTL default (mirrored, BGR)', madctl(ILI9488Full) == [0x48, 0x28, 0x88, 0xE8])
check_true('MADCTL not mirrored', madctl(lambda c: ILI9488Full(c, mirror_x=False, bgr=False))
           == [0x00, 0x60, 0xC0, 0xA0])
check_true('MADCTL mirrored, RGB', madctl(lambda c: ILI9488Full(c, bgr=False))
           == [0x40, 0x20, 0x80, 0xE0])
check_true('ST7789 MADCTL unchanged', madctl(ST7789Full) == [0x00, 0x60, 0xC0, 0xA0])

from periph.chips.display.mipi_dcs_tft import MipiTftMinimal
check_true('mirror_x needs a centred panel', raises(
    lambda: MipiTftMinimal(DisplayConnectionMock(), 128, 160, 2, 1, mirror_x=True)))

conn = DisplayConnectionMock()
ILI9488Minimal(conn, rotation=1, mirror_x=False, invert=True, bgr=False)
s = stream(conn)
check_true('rotation, inversion', (0x36, b'\x60') in s and (0x21, b'') in s)
check_true('rotation 4 rejected', raises(lambda: ILI9488Minimal(DisplayConnectionMock(), rotation=4)))

# --- drawing ---------------------------------------------------------------
conn = DisplayConnectionMock()
d = ILI9488Full(conn)


def drawn(fn):
    n = len(conn.events)
    fn()
    return stream(conn, n)





def pixels(events):
    return events[:-1][:len(window(0, 0, 0, 0)) + 1], data_bytes(events), events[-1]


# Full-scale RGB565 channels become FC on the wire (6 bits, top bit replicated).
RED, GREEN, BLUE = b'\xfc\x00\x00', b'\x00\xfc\x00', b'\x00\x00\xfc'
check_true('fill_rect wire bytes', pixels(drawn(lambda: d.fill_rect(1, 2, 3, 2, 0xF800)))
           == (window(1, 3, 2, 3) + [('W', 0x2C)], RED * 6, 'E'))
# A 3 x 2 bitmap clipped on the left: columns 1 and 2 of each row, cut in source units.
rows = (0xF800, 0x07E0, 0x001F, 0x001F, 0xF800, 0x07E0)
expect = (window(0, 1, 0, 1) + [('W', 0x2C)], GREEN + BLUE + RED + GREEN, 'E')
raw = bytes(b for v in rows for b in (v >> 8, v & 0xFF))
check_true('blit clipped, bytes', pixels(drawn(lambda: d.blit(-1, 0, 3, 2, raw))) == expect)
check_true('blit clipped, 16-bit', pixels(drawn(lambda: d.blit(-1, 0, 3, 2, array('H', rows)))) == expect)
d.begin_pixels(0, 0, 3, 1)
check_true('write_pixels, bytes', data_bytes(drawn(lambda: d.write_pixels(raw[:6]))) == RED + GREEN + BLUE)
check_true('write_pixels, 16-bit', data_bytes(drawn(lambda: d.write_pixels(array('H', rows[:3]))))
           == RED + GREEN + BLUE)
d.end_pixels()
d.set_rotation(1)
check_true('landscape window', drawn(lambda: d.fill_rect(479, 319, 5, 5, 0))[:2] == window(479, 479, 319, 319))
d.set_rotation(0)

# --- generic operations used by this chip ----------------------------------
check_true('sleep waits 120 ms', drawn(d.sleep) == [('bl', False), (0x28, b''), (0x10, b''), ('d', 120)])
check_true('wake', drawn(d.wake) == [(0x11, b''), ('d', 120), (0x29, b''), ('bl', True)])
check_true('scroll area', drawn(lambda: d.set_scroll_area(10, 30)) == [(0x33, b'\x00\x0a\x01\xb8\x00\x1e')])
rconn = DisplayConnectionMock(WireMode.HALF_DUPLEX_PIN)
rd = ILI9488Full(rconn)
rconn.queue_read(b'\x01\x02\x03')
check_true('read_id', rd.read_id() == (0x01, 0x02, 0x03)
           and [c for c, _ in rconn.commands[-3:]] == [0xDA, 0xDB, 0xDC])

# --- ILI9488 settings ------------------------------------------------------
check_true('brightness', drawn(lambda: d.set_brightness(200)) == [(0x51, b'\xc8'), (0x53, b'\x24')])
check_true('content adaptive', drawn(lambda: d.set_content_adaptive(2)) == [(0x55, b'\x02')])
check_true('frame rate', drawn(lambda: d.set_frame_rate()) == [(0xB1, b'\xa0\x11')]
           and drawn(lambda: d.set_frame_rate(15, 3, 31)) == [(0xB1, b'\xf3\x1f')])
check_true('dot inversion', [drawn(lambda v=v: d.set_dot_inversion(v)) for v in (0, 1, 2)]
           == [[(0xB4, bytes((v,)))] for v in (0, 1, 2)])
check_true('power control', drawn(lambda: d.set_power_control(31, 1, 7))
           == [(0xC0, b'\x1f\x01'), (0xC1, b'\x47')])
check_true('vcom', drawn(lambda: d.set_vcom(128)) == [(0xC5, b'\x00\x80\x80')])
pos, neg = bytes(range(15)), bytes(range(20, 35))
check_true('gamma table', drawn(lambda: d.set_gamma_table(pos, neg)) == [(0xE0, pos), (0xE1, neg)])
n = len(conn.events)
for label, fn in (('gamma curve', lambda: d.set_gamma_curve(1)),
                  ('brightness', lambda: d.set_brightness(256)), ('mode', lambda: d.set_content_adaptive(4)),
                  ('frs', lambda: d.set_frame_rate(16)), ('diva', lambda: d.set_frame_rate(10, 4)),
                  ('rtna low', lambda: d.set_frame_rate(10, 0, 15)), ('rtna high', lambda: d.set_frame_rate(10, 0, 32)),
                  ('dots', lambda: d.set_dot_inversion(3)),
                  ('vrh1', lambda: d.set_power_control(0, 1, 0)), ('vrh2', lambda: d.set_power_control(1, 32, 0)),
                  ('bt', lambda: d.set_power_control(1, 1, 2)), ('vcm', lambda: d.set_vcom(129)),
                  ('positive', lambda: d.set_gamma_table(pos[:14], neg)),
                  ('negative', lambda: d.set_gamma_table(pos, neg + b'\x00'))):
    check_true('%s out of range rejected' % label, raises(fn))
check_true('rejected calls send nothing', len(conn.events) == n)

print('%d passed, %d failed' % (passed, failed))
raise SystemExit(1 if failed else 0)
