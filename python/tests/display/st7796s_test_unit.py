"""Unit test for the ST7796S driver and the MIPI DCS TFT base — mocked connection, no hardware."""

from array import array

from periph.chips.display.st7796s import ST7796SFull, ST7796SMinimal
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
UNLOCK = [(0xF0, b'\xc3'), (0xF0, b'\x96')]
LOCK = [(0xF0, b'\x3c'), (0xF0, b'\x69')]
INIT = UNLOCK + [
    (0xB4, b'\x01'), (0xB6, b'\x80\x02\x3b'), (0xE8, bytes.fromhex('408a00002919a533')),
    (0xC1, b'\x06'), (0xC2, b'\xa7'), (0xC5, b'\x18'),
    (0xE0, bytes.fromhex('f0090b0604152f54423c1714181b')),
    (0xE1, bytes.fromhex('e0090b0604032b43423b1614171b'))] + LOCK
conn = DisplayConnectionMock()
d = ST7796SMinimal(conn)
s = stream(conn)
check_true('init head', s[:10] == [
    ('bl', False), 'R', ('d', 120), (0x01, b''), ('d', 120), (0x11, b''), ('d', 120),
    (0x3A, b'\x55'), (0x36, b'\x48'), (0x20, b'')])
n = len(INIT)
check_true('init vendor commands', s[10:10 + n] == INIT and s[10 + n] == (0x13, b''))
check_true('init clears the panel', s[11 + n:14 + n] == window(0, 319, 0, 479) + [('W', 0x2C)]
           and data_bytes(s[11 + n:]) == bytes(320 * 480 * 2))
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
check_true('MADCTL default (mirrored, BGR)', madctl(ST7796SFull) == [0x48, 0x28, 0x88, 0xE8])
check_true('MADCTL not mirrored', madctl(lambda c: ST7796SFull(c, mirror_x=False, bgr=False))
           == [0x00, 0x60, 0xC0, 0xA0])
check_true('MADCTL mirrored, RGB', madctl(lambda c: ST7796SFull(c, bgr=False))
           == [0x40, 0x20, 0x80, 0xE0])
check_true('ST7789 MADCTL unchanged', madctl(ST7789Full) == [0x00, 0x60, 0xC0, 0xA0])

from periph.chips.display.mipi_dcs_tft import MipiTftMinimal
check_true('mirror_x needs a centred panel', raises(
    lambda: MipiTftMinimal(DisplayConnectionMock(), 128, 160, 2, 1, mirror_x=True)))

conn = DisplayConnectionMock()
ST7796SMinimal(conn, rotation=1, mirror_x=False, invert=True, bgr=False)
s = stream(conn)
check_true('rotation, inversion', (0x36, b'\x60') in s and (0x21, b'') in s)
check_true('rotation 4 rejected', raises(lambda: ST7796SMinimal(DisplayConnectionMock(), rotation=4)))

# --- drawing ---------------------------------------------------------------
conn = DisplayConnectionMock()
d = ST7796SFull(conn)


def drawn(fn):
    n = len(conn.events)
    fn()
    return stream(conn, n)


check_true('fill_rect wire bytes', drawn(lambda: d.fill_rect(1, 2, 3, 2, 0x1234))
           == window(1, 3, 2, 3) + [('W', 0x2C), ('D', b'\x12\x34' * 6), 'E'])
d.set_rotation(1)
check_true('landscape window', drawn(lambda: d.fill_rect(479, 319, 5, 5, 0))[:2] == window(479, 479, 319, 319))
d.set_rotation(0)

# --- generic operations used by this chip ----------------------------------
check_true('sleep waits 120 ms', drawn(d.sleep) == [('bl', False), (0x28, b''), (0x10, b''), ('d', 120)])
check_true('wake', drawn(d.wake) == [(0x11, b''), ('d', 120), (0x29, b''), ('bl', True)])
check_true('scroll area', drawn(lambda: d.set_scroll_area(10, 30)) == [(0x33, b'\x00\x0a\x01\xb8\x00\x1e')])
rconn = DisplayConnectionMock(WireMode.HALF_DUPLEX_PIN)
rd = ST7796SFull(rconn)
rconn.queue_read(b'\x01\x02\x03')
check_true('read_id', rd.read_id() == (0x01, 0x02, 0x03)
           and [c for c, _ in rconn.commands[-3:]] == [0xDA, 0xDB, 0xDC])

# --- ST7796S settings ------------------------------------------------------
def locked(*commands):
    return UNLOCK + list(commands) + LOCK


check_true('brightness', drawn(lambda: d.set_brightness(200)) == [(0x51, b'\xc8'), (0x53, b'\x24')])
check_true('content adaptive', drawn(lambda: d.set_content_adaptive(2)) == [(0x55, b'\x02')])
check_true('frame rate', drawn(lambda: d.set_frame_rate()) == locked((0xB1, b'\xa0\x10'))
           and drawn(lambda: d.set_frame_rate(15, 31, 3)) == locked((0xB1, b'\xf3\x1f')))
check_true('dot inversion', [drawn(lambda v=v: d.set_dot_inversion(v)) for v in (0, 1, 2)]
           == [locked((0xB4, bytes((v,)))) for v in (0, 1, 2)])
check_true('power control', drawn(lambda: d.set_power_control(39)) == locked((0xC1, b'\x27')))
check_true('gate voltages', drawn(lambda: d.set_gate_voltages(2, 5)) == locked((0xC0, b'\x80\x25')))
check_true('vcom', drawn(lambda: d.set_vcom(63)) == locked((0xC5, b'\x3f')))
check_true('vcom offset', drawn(lambda: d.set_vcom_offset(-32)) == locked((0xC6, b'\xa0'))
           and drawn(lambda: d.set_vcom_offset(-1)) == locked((0xC6, b'\xbf'))
           and drawn(lambda: d.set_vcom_offset(31)) == locked((0xC6, b'\x9f')))
pos, neg = bytes(range(14)), bytes(range(20, 34))
check_true('gamma table', drawn(lambda: d.set_gamma_table(pos, neg)) == locked((0xE0, pos), (0xE1, neg)))
n = len(conn.events)
for label, fn in (('gamma curve', lambda: d.set_gamma_curve(1)),
                  ('brightness', lambda: d.set_brightness(256)), ('mode', lambda: d.set_content_adaptive(4)),
                  ('frs', lambda: d.set_frame_rate(16)), ('rtna', lambda: d.set_frame_rate(10, 32)),
                  ('diva', lambda: d.set_frame_rate(10, 16, 4)), ('dots', lambda: d.set_dot_inversion(3)),
                  ('vrh', lambda: d.set_power_control(40)), ('vghs', lambda: d.set_gate_voltages(8, 0)),
                  ('vgls', lambda: d.set_gate_voltages(0, -1)), ('vcmp', lambda: d.set_vcom(64)),
                  ('offset', lambda: d.set_vcom_offset(32)), ('offset low', lambda: d.set_vcom_offset(-33)),
                  ('positive', lambda: d.set_gamma_table(pos[:13], neg)),
                  ('negative', lambda: d.set_gamma_table(pos, neg + b'\x00'))):
    check_true('%s out of range rejected' % label, raises(fn))
check_true('rejected calls send nothing', len(conn.events) == n)

print('%d passed, %d failed' % (passed, failed))
raise SystemExit(1 if failed else 0)
