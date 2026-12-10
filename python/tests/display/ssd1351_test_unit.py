"""Unit test for the SSD1351 driver — mocked display connection, no hardware."""

from periph.chips.display.ssd1351 import SSD1351Full, SSD1351Minimal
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


def stream(conn, start=0):
    """Commands as (cmd, params bytes); data events as ('D', n); resets/delays as tuples."""
    out = []
    for e in conn.events[start:]:
        if e[0] == 'command':
            out.append((e[1], e[2]))
        elif e[0] == 'data':
            out.append(('D', len(e[1])))
        elif e[0] == 'delay':
            out.append(('d', e[1]))
        elif e[0] == 'reset':
            out.append('R')
    return out


def total_data(conn, start=0):
    n = 0
    for e in conn.events[start:]:
        if e[0] == 'data':
            n += len(e[1])
        elif e[0] == 'command' and e[1] == 0x5C:
            n += len(e[2])
    return n


# --- initialisation -------------------------------------------------------
conn = DisplayConnectionMock()
d = SSD1351Minimal(conn)
s = stream(conn)
check_true('init head', s[:15] == [
    'R', ('d', 100), (0xFD, b'\x12'), (0xFD, b'\xb1'), (0xAE, b''), (0xCA, b'\x7f'), (0xA1, b'\x00'),
    (0xA2, b'\x00'), (0xA0, b'\x44'), (0xB9, b''), (0xC1, b'\x8a\x51\x8a'), (0xC7, b'\x0f'), (0xA6, b''),
    (0x15, b'\x00\x7f'), (0x75, b'\x00\x7f')])
check_true('init clears 32768 bytes after 0x5C', s[15][0] == 0x5C and total_data(conn) == 32768)
check_true('init ends with display on and 200 ms', s[-2] == (0xAF, b'') and s[-1] == ('d', 200))
check_true('geometry', d.width == 128 and d.height == 128)
check_true('framebuffer 32768 bytes zero', len(d._fb) == 32768 and not any(d._fb))

conn = DisplayConnectionMock()
SSD1351Minimal(conn, 128, 96, 0x74)
s = stream(conn)
check_true('init height and remap options', (0xCA, b'\x5f') in s and (0xA0, b'\x74') in s)
for args in ((0, 128), (129, 128), (128, 15), (128, 129)):
    try:
        SSD1351Minimal(DisplayConnectionMock(), *args)
        check_true('invalid size %s rejected' % (args,), False)
    except ValueError:
        check_true('invalid size %s rejected' % (args,), True)

# --- framebuffer ----------------------------------------------------------
conn = DisplayConnectionMock()
d = SSD1351Full(conn)
d.set_pixel(0, 0, d.RED)
check_true('pixel RGB565 high byte first', d._fb[0] == 0xF8 and d._fb[1] == 0x00)
d.set_pixel(127, 127, d.BLUE)
check_true('last pixel position', d._fb[32766] == 0x00 and d._fb[32767] == 0x1F)
d.set_pixel(1, 2, 0x1234)
check_true('index and readback', d._fb[(2 * 128 + 1) * 2] == 0x12 and d.get_pixel(1, 2) == 0x1234)
d.set_pixel(-1, 0)
d.set_pixel(0, -1)
d.set_pixel(128, 0)
d.set_pixel(0, 128)
check_true('out of range ignored', d._fb[0] == 0xF8 and d.get_pixel(200, 200) == 0)
d.clear(d.GREEN)
check_true('clear fills', d.get_pixel(0, 0) == d.GREEN and d.get_pixel(127, 127) == d.GREEN)
d.fill(d.WHITE)
check_true('fill same-byte colour', d.get_pixel(50, 30) == d.WHITE and len(d._fb) == 32768)
check_true('rgb packing', SSD1351Full.rgb(255, 0, 0) == 0xF800 and SSD1351Full.rgb(0, 255, 0) == 0x07E0
           and SSD1351Full.rgb(0, 0, 255) == 0x001F and SSD1351Full.rgb(255, 255, 255) == 0xFFFF)
d.clear()
d.draw_line(0, 0, 4, 4, d.WHITE)
check_true('line diagonal', d.get_pixel(0, 0) == d.WHITE and d.get_pixel(2, 2) == d.WHITE
           and d.get_pixel(4, 4) == d.WHITE and d.get_pixel(4, 0) == 0)
d.clear()
d.draw_rect(2, 2, 4, 3, d.WHITE)
check_true('rect outline', d.get_pixel(2, 2) == d.WHITE and d.get_pixel(5, 4) == d.WHITE
           and d.get_pixel(3, 3) == 0 and d.get_pixel(6, 2) == 0)
d.draw_rect(10, 10, 3, 3, d.RED, True)
check_true('rect filled', d.get_pixel(11, 11) == d.RED and d.get_pixel(13, 13) == 0)
d.blit(20, 20, bytes([0, 1, 0, 2, 0, 3, 0, 4]), 2, 2)
check_true('blit', [d.get_pixel(20, 20), d.get_pixel(21, 20), d.get_pixel(20, 21), d.get_pixel(21, 21)] == [1, 2, 3, 4])

# --- show / show_region ---------------------------------------------------
conn = DisplayConnectionMock()
d = SSD1351Full(conn)
d.clear(d.RED)
n = len(conn.events)
d.show()
s = stream(conn, n)
check_true('show window then one Write RAM', len(s) == 3 and s[0] == (0x15, b'\x00\x7f') and s[1] == (0x75, b'\x00\x7f')
           and s[2][0] == 0x5C and len(s[2][1]) == 32768)
check_true('show first data byte', conn.events[n + 2][2][0] == 0xF8)
conn = DisplayConnectionMock()
d = SSD1351Full(conn, 128, 96)
n = len(conn.events)
d.show()
s = stream(conn, n)
check_true('show 128 x 96', s[0] == (0x15, b'\x00\x7f') and s[1] == (0x75, b'\x00\x5f') and len(s[2][1]) == 24576)
conn = DisplayConnectionMock()
d = SSD1351Full(conn)
d.set_pixel(10, 20, 0x1234)
d.set_pixel(13, 21, 0x5678)
n = len(conn.events)
d.show_region(10, 20, 4, 2)
s = stream(conn, n)
check_true('show_region window', s[:2] == [(0x15, b'\x0a\x0d'), (0x75, b'\x14\x15')])
data = conn.events[n + 2][2]
check_true('show_region data', len(data) == 16 and data[0:2] == b'\x12\x34' and data[14:16] == b'\x56\x78')
n = len(conn.events)
d.show_region(120, 120, 20, 20)
s = stream(conn, n)
check_true('show_region clipped', s[0] == (0x15, b'\x78\x7f') and s[1] == (0x75, b'\x78\x7f') and len(s[2][1]) == 128)
n = len(conn.events)
d.show_region(200, 0, 5, 5)
check_true('show_region off panel no-op', len(conn.events) == n)

# --- settings -------------------------------------------------------------
conn = DisplayConnectionMock()
d = SSD1351Full(conn)


def run(label, fn, expect):
    n = len(conn.events)
    fn()
    check_true(label, stream(conn, n) == expect)


run('contrast', lambda: d.set_contrast(1, 2, 3), [(0xC1, b'\x01\x02\x03')])
run('master contrast 16', lambda: d.set_master_contrast(16), [(0xC7, b'\x0f')])
run('master contrast clamped low', lambda: d.set_master_contrast(0), [(0xC7, b'\x00')])
run('mode off', lambda: d.set_display_mode(d.MODE_OFF), [(0xA4, b'')])
run('mode on', lambda: d.set_display_mode(d.MODE_ON), [(0xA5, b'')])
run('mode normal', lambda: d.set_display_mode(d.MODE_NORMAL), [(0xA6, b'')])
run('mode inverse', lambda: d.set_display_mode(d.MODE_INVERSE), [(0xA7, b'')])
run('remap raw', lambda: d.set_remap(0x74), [(0xA0, b'\x74')])
run('flip none keeps other bits', lambda: d.set_flip(False, False), [(0xA0, b'\x64')])
run('flip both', lambda: d.set_flip(True, True), [(0xA0, b'\x76')])
run('color order false', lambda: d.set_color_order(False), [(0xA0, b'\x72')])
run('color order true', lambda: d.set_color_order(True), [(0xA0, b'\x76')])
run('start line masked', lambda: d.set_start_line(0xFF), [(0xA1, b'\x7f')])
run('display offset', lambda: d.set_display_offset(32), [(0xA2, b'\x20')])
run('multiplex', lambda: d.set_multiplex(96), [(0xCA, b'\x5f')])
run('multiplex clamped', lambda: d.set_multiplex(4), [(0xCA, b'\x0f')])
run('clock', lambda: d.set_clock(1, 13), [(0xB3, b'\xd1')])
run('phase length', lambda: d.set_phase_length(2, 8), [(0xB1, b'\x82')])
run('second precharge', lambda: d.set_second_precharge(8), [(0xB6, b'\x08')])
run('precharge voltage masked', lambda: d.set_precharge_voltage(0xFF), [(0xBB, b'\x1f')])
run('vcomh', lambda: d.set_vcomh(5), [(0xBE, b'\x05')])
run('gray table None is linear', lambda: d.set_gray_table(None), [(0xB9, b'')])
table = [2 * i for i in range(63)]
run('gray table 63 values', lambda: d.set_gray_table(table), [(0xB8, bytes(table))])
for label, bad in (('short', table[:62]), ('non-increasing', [0, 1] + table[2:]), ('too large', [0] * 62 + [200])):
    try:
        d.set_gray_table(bad)
        check_true('gray table %s rejected' % label, False)
    except ValueError:
        check_true('gray table %s rejected' % label, True)
run('vsl internal', lambda: d.set_vsl(True), [(0xB4, b'\xa2\xb5\x55')])
run('vsl external', lambda: d.set_vsl(False), [(0xB4, b'\xa0\xb5\x55')])
run('vdd regulator external', lambda: d.set_vdd_regulator(False), [(0xAB, b'\x00')])
run('gpio', lambda: d.set_gpio(2, 3), [(0xB5, b'\x0e')])
run('command lock', lambda: d.set_command_lock(True), [(0xFD, b'\x16')])
run('command unlock', lambda: d.set_command_lock(False), [(0xFD, b'\x12')])
run('scroll right', lambda: d.scroll_horizontal(True, 1, 0, 128, 1), [(0x96, b'\x01\x00\x80\x00\x01')])
run('scroll left', lambda: d.scroll_horizontal(False, 2, 8, 16, 3), [(0x96, b'\x82\x08\x10\x00\x03')])
run('scroll start', d.scroll_start, [(0x9F, b'')])
n = len(conn.events)
d.scroll_stop()
s = stream(conn, n)
check_true('scroll_stop rewrites the RAM', s[0] == (0x9E, b'') and s[1][0] == 0x15 and s[3][0] == 0x5C)
run('display off/on', lambda: (d.display_off(), d.display_on()), [(0xAE, b''), (0xAF, b'')])
run('sleep shallow', d.sleep, [(0xAE, b'')])
run('wake shallow', d.wake, [(0xAF, b''), ('d', 200)])
run('sleep deep', lambda: d.sleep(True), [(0xAE, b''), (0xAB, b'\x00')])
run('wake deep', d.wake, [(0xAB, b'\x01'), ('d', 1), (0xAF, b''), ('d', 200)])
run('raw command with params', lambda: d.send_command(0xAA, b'\x12\x34'), [(0xAA, b'\x12\x34')])

print('%d passed, %d failed' % (passed, failed))
raise SystemExit(1 if failed else 0)
