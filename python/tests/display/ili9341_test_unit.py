"""Unit test for the ILI9341 driver and the MIPI DCS TFT base — mocked connection, no hardware."""

from array import array

from periph.chips.display.ili9341 import ILI9341Full, ILI9341Minimal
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
    (0xCF, b'\x00\xc1\x30'), (0xED, b'\x64\x03\x12\x81'), (0xE8, b'\x85\x00\x78'),
    (0xCB, b'\x39\x2c\x00\x34\x02'), (0xF7, b'\x20'), (0xEA, b'\x00\x00'),
    (0xC0, b'\x23'), (0xC1, b'\x10'), (0xC5, b'\x3e\x28'), (0xC7, b'\x86'),
    (0xB1, b'\x00\x18'), (0xB6, b'\x08\x82\x27'), (0xF2, b'\x00'), (0x26, b'\x01'),
    (0xE0, bytes.fromhex('0f312b0c0e084ef1370710030e0900')),
    (0xE1, bytes.fromhex('000e1403110731c148080f0c31360f'))]
conn = DisplayConnectionMock()
d = ILI9341Minimal(conn)
s = stream(conn)
check_true('init head', s[:10] == [
    ('bl', False), 'R', ('d', 120), (0x01, b''), ('d', 120), (0x11, b''), ('d', 120),
    (0x3A, b'\x55'), (0x36, b'\x48'), (0x20, b'')])
check_true('init vendor commands', s[10:26] == INIT and s[26] == (0x13, b''))
check_true('init clears the panel', s[27:30] == window(0, 239, 0, 319) + [('W', 0x2C)]
           and data_bytes(s[27:]) == bytes(240 * 320 * 2))
check_true('init ends with display on and backlight', s[-3:] == ['E', (0x29, b''), ('bl', True)])
check_true('default geometry', d.width == 240 and d.height == 320)


def madctl(make):
    conn = DisplayConnectionMock()
    d = make(conn)
    n = len(conn.events)
    for r in range(4):
        d.set_rotation(r)
    return [e[1][0] for e in stream(conn, n)]


# --- mirror_x in the base -------------------------------------------------
check_true('MADCTL default (mirrored, BGR)', madctl(ILI9341Full) == [0x48, 0x28, 0x88, 0xE8])
check_true('MADCTL not mirrored', madctl(lambda c: ILI9341Full(c, mirror_x=False, bgr=False))
           == [0x00, 0x60, 0xC0, 0xA0])
check_true('MADCTL mirrored, RGB', madctl(lambda c: ILI9341Full(c, bgr=False))
           == [0x40, 0x20, 0x80, 0xE0])
check_true('ST7789 MADCTL unchanged', madctl(ST7789Full) == [0x00, 0x60, 0xC0, 0xA0])

from periph.chips.display.mipi_dcs_tft import MipiTftMinimal
check_true('mirror_x needs a centred panel', raises(
    lambda: MipiTftMinimal(DisplayConnectionMock(), 128, 160, 2, 1, mirror_x=True)))

conn = DisplayConnectionMock()
ILI9341Minimal(conn, rotation=1, mirror_x=False, invert=True, bgr=False)
s = stream(conn)
check_true('rotation, inversion', (0x36, b'\x60') in s and (0x21, b'') in s)
check_true('rotation 4 rejected', raises(lambda: ILI9341Minimal(DisplayConnectionMock(), rotation=4)))

# --- drawing ---------------------------------------------------------------
conn = DisplayConnectionMock()
d = ILI9341Full(conn)


def drawn(fn):
    n = len(conn.events)
    fn()
    return stream(conn, n)


check_true('fill_rect wire bytes', drawn(lambda: d.fill_rect(1, 2, 3, 2, 0x1234))
           == window(1, 3, 2, 3) + [('W', 0x2C), ('D', b'\x12\x34' * 6), 'E'])
d.set_rotation(1)
check_true('landscape window', drawn(lambda: d.fill_rect(319, 239, 5, 5, 0))[:2] == window(319, 319, 239, 239))
d.set_rotation(0)

# --- generic operations used by this chip ----------------------------------
check_true('sleep waits 120 ms', drawn(d.sleep) == [('bl', False), (0x28, b''), (0x10, b''), ('d', 120)])
check_true('wake', drawn(d.wake) == [(0x11, b''), ('d', 120), (0x29, b''), ('bl', True)])
check_true('scroll area', drawn(lambda: d.set_scroll_area(10, 30)) == [(0x33, b'\x00\x0a\x01\x18\x00\x1e')])
rconn = DisplayConnectionMock(WireMode.HALF_DUPLEX_PIN)
rd = ILI9341Full(rconn)
rconn.queue_read(b'\x00\x93\x41')
check_true('read_id', rd.read_id() == (0x00, 0x93, 0x41)
           and [c for c, _ in rconn.commands[-3:]] == [0xDA, 0xDB, 0xDC])

# --- ILI9341 settings ------------------------------------------------------
check_true('brightness', drawn(lambda: d.set_brightness(200)) == [(0x51, b'\xc8'), (0x53, b'\x24')])
check_true('content adaptive', drawn(lambda: d.set_content_adaptive(2)) == [(0x55, b'\x02')])
check_true('frame rate', drawn(lambda: d.set_frame_rate(24)) == [(0xB1, b'\x00\x18')]
           and drawn(lambda: d.set_frame_rate(31, 3)) == [(0xB1, b'\x03\x1f')])
check_true('inversion control', drawn(lambda: d.set_inversion_control(True, False, False)) == [(0xB4, b'\x04')]
           and drawn(lambda: d.set_inversion_control(False, True, True)) == [(0xB4, b'\x03')])
check_true('power control', drawn(lambda: d.set_power_control(35, 2)) == [(0xC0, b'\x23'), (0xC1, b'\x12')])
check_true('vcom', drawn(lambda: d.set_vcom(62, 40)) == [(0xC5, b'\x3e\x28')])
check_true('vcom offset', drawn(lambda: d.set_vcom_offset(-58)) == [(0xC7, b'\x86')]
           and drawn(lambda: d.set_vcom_offset(63)) == [(0xC7, b'\xff')])
table = bytes(range(15))
check_true('gamma table', drawn(lambda: d.set_gamma_table(table, table)) == [(0xE0, table), (0xE1, table)])
n = len(conn.events)
for label, fn in (('brightness', lambda: d.set_brightness(256)), ('mode', lambda: d.set_content_adaptive(4)),
                  ('rtna low', lambda: d.set_frame_rate(15)), ('rtna high', lambda: d.set_frame_rate(32)),
                  ('diva', lambda: d.set_frame_rate(24, 4)),
                  ('vrh', lambda: d.set_power_control(2, 0)), ('bt', lambda: d.set_power_control(35, 4)),
                  ('vmh', lambda: d.set_vcom(128, 0)), ('vml', lambda: d.set_vcom(0, 101)),
                  ('offset', lambda: d.set_vcom_offset(64)), ('offset low', lambda: d.set_vcom_offset(-64)),
                  ('gamma table', lambda: d.set_gamma_table(table[:14], table))):
    check_true('%s out of range rejected' % label, raises(fn))
check_true('rejected calls send nothing', len(conn.events) == n)

print('%d passed, %d failed' % (passed, failed))
raise SystemExit(1 if failed else 0)
