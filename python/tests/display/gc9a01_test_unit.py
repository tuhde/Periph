"""Unit test for the GC9A01 driver and the MIPI DCS TFT base — mocked connection, no hardware."""

from array import array

from periph.chips.display.gc9a01 import GC9A01Full, GC9A01Minimal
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
    (0xEF, b''), (0xEB, b'\x14'), (0xFE, b''), (0xEF, b''), (0xEB, b'\x14'),
    (0x84, b'\x40'), (0x85, b'\xff'), (0x86, b'\xff'), (0x87, b'\xff'),
    (0x88, b'\x0a'), (0x89, b'\x21'), (0x8A, b'\x00'), (0x8B, b'\x80'),
    (0x8C, b'\x01'), (0x8D, b'\x01'), (0x8E, b'\xff'), (0x8F, b'\xff'),
    (0xB6, b'\x00\x00'),
    (0x90, b'\x08\x08\x08\x08'), (0xBD, b'\x06'), (0xBC, b'\x00'),
    (0xFF, b'\x60\x01\x04'),
    (0xC3, b'\x13'), (0xC4, b'\x13'), (0xC9, b'\x22'),          # grayscale voltages
    (0xBE, b'\x11'), (0xE1, b'\x10\x0e'), (0xDF, b'\x21\x0c\x02'),
    (0xF0, b'\x45\x09\x08\x08\x26\x2a'),                       # gamma 1
    (0xF1, b'\x43\x70\x72\x36\x37\x6f'),                       # gamma 2
    (0xF2, b'\x45\x09\x08\x08\x26\x2a'),                       # gamma 3
    (0xF3, b'\x43\x70\x72\x36\x37\x6f'),                       # gamma 4
    (0xED, b'\x1b\x0b'), (0xAE, b'\x77'), (0xCD, b'\x63'),
    (0xE8, b'\x34'),                                           # 4-dot inversion
    (0x62, b'\x18\x0d\x71\xed\x70\x70\x18\x0f\x71\xef\x70\x70'),
    (0x63, b'\x18\x11\x71\xf1\x70\x70\x18\x13\x71\xf3\x70\x70'),
    (0x64, b'\x28\x29\xf1\x01\xf1\x00\x07'),
    (0x66, b'\x3c\x00\xcd\x67\x45\x45\x10\x00\x00\x00'),
    (0x67, b'\x00\x3c\x00\x00\x00\x01\x54\x10\x32\x98'),
    (0x74, b'\x10\x85\x80\x00\x00\x4e\x00'),
    (0x98, b'\x3e\x07'),
]
conn = DisplayConnectionMock()
d = GC9A01Minimal(conn)
s = stream(conn)
check_true('init head', s[:10] == [
    ('bl', False), 'R', ('d', 120), (0x01, b''), ('d', 150), (0x11, b''), ('d', 120),
    (0x3A, b'\x55'), (0x36, b'\x48'), (0x21, b'')])
n = len(INIT)
check_true('init vendor commands', s[10:10 + n] == INIT and s[10 + n] == (0x13, b''))
check_true('init clears the panel', s[11 + n:14 + n] == window(0, 239, 0, 239) + [('W', 0x2C)]
           and data_bytes(s[11 + n:]) == bytes(240 * 240 * 2))
check_true('init ends with display on and backlight', s[-3:] == ['E', (0x29, b''), ('bl', True)])
check_true('no TEON, no GAMSET', not any(isinstance(e, tuple) and e[0] in (0x35, 0x26) for e in s))
check_true('default geometry', d.width == 240 and d.height == 240)


def madctl(make):
    conn = DisplayConnectionMock()
    d = make(conn)
    n = len(conn.events)
    for r in range(4):
        d.set_rotation(r)
    return [e[1][0] for e in stream(conn, n)]


# --- mirror_x in the base -------------------------------------------------
check_true('MADCTL default (mirrored, BGR)', madctl(GC9A01Full) == [0x48, 0x28, 0x88, 0xE8])
check_true('MADCTL not mirrored', madctl(lambda c: GC9A01Full(c, mirror_x=False, bgr=False))
           == [0x00, 0x60, 0xC0, 0xA0])
check_true('MADCTL mirrored, RGB', madctl(lambda c: GC9A01Full(c, bgr=False))
           == [0x40, 0x20, 0x80, 0xE0])
check_true('ST7789 MADCTL unchanged', madctl(ST7789Full) == [0x00, 0x60, 0xC0, 0xA0])

from periph.chips.display.mipi_dcs_tft import MipiTftMinimal
check_true('mirror_x needs a centred panel', raises(
    lambda: MipiTftMinimal(DisplayConnectionMock(), 128, 160, 2, 1, mirror_x=True)))

conn = DisplayConnectionMock()
GC9A01Minimal(conn, rotation=1, mirror_x=False, invert=False, bgr=False)
s = stream(conn)
check_true('rotation, inversion', (0x36, b'\x60') in s and (0x20, b'') in s)
check_true('rotation 4 rejected', raises(lambda: GC9A01Minimal(DisplayConnectionMock(), rotation=4)))

# --- drawing ---------------------------------------------------------------
conn = DisplayConnectionMock()
d = GC9A01Full(conn)


def drawn(fn):
    n = len(conn.events)
    fn()
    return stream(conn, n)


check_true('fill_rect wire bytes', drawn(lambda: d.fill_rect(1, 2, 3, 2, 0x1234))
           == window(1, 3, 2, 3) + [('W', 0x2C), ('D', b'\x12\x34' * 6), 'E'])
d.set_rotation(1)
check_true('landscape window', drawn(lambda: d.fill_rect(239, 239, 5, 5, 0))[:2] == window(239, 239, 239, 239))
d.set_rotation(0)

# --- generic operations used by this chip ----------------------------------
check_true('sleep waits 120 ms', drawn(d.sleep) == [('bl', False), (0x28, b''), (0x10, b''), ('d', 120)])
check_true('wake', drawn(d.wake) == [(0x11, b''), ('d', 120), (0x29, b''), ('bl', True)])
check_true('scroll area', drawn(lambda: d.set_scroll_area(10, 30)) == [(0x33, b'\x00\x0a\x00\xc8\x00\x1e')])
rconn = DisplayConnectionMock(WireMode.HALF_DUPLEX_PIN)
rd = GC9A01Full(rconn)
rconn.queue_read(b'\x00\x9a\x01')
check_true('read_id', rd.read_id() == (0x00, 0x9A, 0x01)
           and [c for c, _ in rconn.commands[-3:]] == [0xDA, 0xDB, 0xDC])

# --- GC9A01 settings -------------------------------------------------------
check_true('brightness', drawn(lambda: d.set_brightness(200)) == [(0x51, b'\xc8'), (0x53, b'\x24')])
check_true('dot inversion', [drawn(lambda v=v: d.set_dot_inversion(v)) for v in (0, 1, 2, 4, 8)]
           == [[(0xE8, bytes((c,)))] for c in (0x04, 0x14, 0x24, 0x34, 0x44)])
check_true('power control', drawn(lambda: d.set_power_control(19, 18, 34))
           == [(0xC3, b'\x13'), (0xC4, b'\x12'), (0xC9, b'\x22')])
pos, neg = bytes(range(12)), bytes(range(20, 32))
check_true('gamma table', drawn(lambda: d.set_gamma_table(pos, neg))
           == [(0xF2, pos[:6]), (0xF3, pos[6:]), (0xF0, neg[:6]), (0xF1, neg[6:])])
n = len(conn.events)
for label, fn in (('gamma curve', lambda: d.set_gamma_curve(1)),
                  ('brightness', lambda: d.set_brightness(256)), ('dots', lambda: d.set_dot_inversion(3)),
                  ('vreg1a', lambda: d.set_power_control(128, 0, 0)),
                  ('vreg1b', lambda: d.set_power_control(0, -1, 0)),
                  ('vrh', lambda: d.set_power_control(0, 0, 64)),
                  ('positive', lambda: d.set_gamma_table(pos[:11], neg)),
                  ('negative', lambda: d.set_gamma_table(pos, neg + b'\x00'))):
    check_true('%s out of range rejected' % label, raises(fn))
check_true('rejected calls send nothing', len(conn.events) == n)

print('%d passed, %d failed' % (passed, failed))
raise SystemExit(1 if failed else 0)
