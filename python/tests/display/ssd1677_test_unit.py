"""Unit test for the SSD1677 driver — mocked display connection, no hardware."""

import sys

from periph.chips.display.ssd1677 import SSD1677Full, SSD1677Minimal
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


def check_raises(label, exc, fn):
    try:
        fn()
    except exc:
        check_true(label, True)
    except Exception as e:  # noqa: BLE001
        check_true('%s (raised %r)' % (label, e), False)
    else:
        check_true('%s (nothing raised)' % label, False)


def make(width=16, height=2):
    conn = DisplayConnectionMock()
    d = SSD1677Full(conn, width=width, height=height)
    conn.events.clear()
    conn.holds.clear()
    return conn, d


# --- initialisation -------------------------------------------------------
conn = DisplayConnectionMock()
SSD1677Minimal(conn)
check_true('init: 10 ms, reset, wait BUSY (active high)',
           conn.events[:3] == [('delay', 10), ('reset',), ('wait_busy', True, 60000)])
check_true('init: SWRESET, wait, 10 ms',
           conn.events[3:6] == [('command', 0x12, b''), ('wait_busy', True, 60000), ('delay', 10)])
check_true('init: command sequence',
           conn.commands == [(0x12, b''), (0x01, b'\xdf\x01\x00'), (0x11, b'\x03'),
                             (0x44, b'\x00\x00\x1f\x03'), (0x45, b'\x00\x00\xdf\x01'), (0x3C, b'\x05'),
                             (0x18, b'\x80'), (0x0C, b'\xae\xc7\xc3\xc0\x40'), (0x4E, b'\x00\x00'),
                             (0x4F, b'\x00\x00')])
check_true('init: ends with a BUSY wait', conn.events[-1] == ('wait_busy', True, 60000))
check_true('init: every command holds CS', all(conn.holds))

check_raises('width not a multiple of 8', ValueError,
             lambda: SSD1677Minimal(DisplayConnectionMock(), width=122))
check_raises('width above 960', ValueError,
             lambda: SSD1677Minimal(DisplayConnectionMock(), width=968))
check_raises('height above 680', ValueError,
             lambda: SSD1677Minimal(DisplayConnectionMock(), height=681))

bad = DisplayConnectionMock()
bad.ready = False
check_raises('init timeout raises', TimeoutError, lambda: SSD1677Minimal(bad))

# --- framebuffer mapping --------------------------------------------------
conn, d = make()
check_true('white after init', d.get_pixel(0, 0) == d.WHITE)
d.set_pixel(0, 0)
d.set_pixel(9, 1, d.RED)
check_true('black pixel', d.get_pixel(0, 0) == d.BLACK and d._bw[0] == 0x7F)
check_true('red pixel planes', d.get_pixel(9, 1) == d.RED and d._red[3] == 0x40 and d._bw[3] == 0xBF)
d.set_pixel(16, 0)
d.set_pixel(0, -1)
check_true('out of range ignored', d._bw[1] == 0xFF)

# --- show -----------------------------------------------------------------
d.show()
check_true('show: counters, BW plane, counters, red plane, sequence',
           conn.commands == [(0x4E, b'\x00\x00'), (0x4F, b'\x00\x00'), (0x24, b'\x7f\xff\xff\xbf'),
                             (0x4E, b'\x00\x00'), (0x4F, b'\x00\x00'), (0x26, b'\x00\x00\x00\x40'),
                             (0x22, b'\xf7'), (0x20, b'')])
check_true('show: waits after activation', conn.events[-1] == ('wait_busy', True, 60000))
check_true('show: every command holds CS', all(conn.holds))

conn, d = make()
d.show()
check_true('show without red streams zeros', (0x26, bytes(4)) in conn.commands)

conn, d = make()
d.set_update_mode(d.MODE_BW)
d.refresh()
check_true('refresh in B/W mode', conn.commands == [(0x22, b'\xff'), (0x20, b'')])

# --- region ---------------------------------------------------------------
conn, d = make(32, 4)
d.set_pixel(8, 1)
d.show_region(9, 1, 3, 2)
check_true('show_region: byte-aligned window, rows, restore',
           conn.commands == [(0x44, b'\x08\x00\x0f\x00'), (0x45, b'\x01\x00\x02\x00'),
                             (0x4E, b'\x08\x00'), (0x4F, b'\x01\x00'), (0x24, b'\x7f\xff'),
                             (0x4E, b'\x08\x00'), (0x4F, b'\x01\x00'), (0x26, b'\x00\x00'),
                             (0x44, b'\x00\x00\x1f\x00'), (0x45, b'\x00\x00\x03\x00'),
                             (0x22, b'\xf7'), (0x20, b'')])
check_raises('empty region', ValueError, lambda: d.show_region(0, 0, 0, 1))
check_raises('region outside the panel', ValueError, lambda: d.show_region(32, 0, 8, 1))

# --- flip -----------------------------------------------------------------
conn, d = make()
d.set_flip(True, True)
check_true('flip: data entry, window and counters reversed',
           conn.commands == [(0x11, b'\x00'), (0x44, b'\x0f\x00\x00\x00'), (0x45, b'\x01\x00\x00\x00'),
                             (0x4E, b'\x0f\x00'), (0x4F, b'\x01\x00')])
d.set_pixel(0, 0)
conn.events.clear()
d.show()
check_true('flip: bytes are bit-reversed', (0x24, b'\xfe\xff\xff\xff') in conn.commands)
check_true('flip: framebuffer unchanged', d._bw[0] == 0x7F)

# --- sleep / wake ---------------------------------------------------------
conn, d = make()
d.sleep()
check_true('deep sleep', conn.commands == [(0x10, b'\x03')] and conn.events[-1][0] == 'command')
conn.events.clear()
d.show()
check_true('show after sleep resets and re-initialises', conn.reset_count == 1)
conn.events.clear()
d.wake()
check_true('wake resets and re-initialises', conn.reset_count == 1 and (0x12, b'') in conn.commands)

# --- settings -------------------------------------------------------------
conn, d = make()


def last(fn, *args):
    conn.events.clear()
    fn(*args)
    return conn.commands[-1]


check_true('gate scan', last(d.set_gate_scan, True, False) == (0x01, b'\x01\x00\x04'))
check_true('VGH 20 V', last(d.set_gate_voltage, 20.0) == (0x03, b'\x17'))
check_true('VGH 12 V', last(d.set_gate_voltage, 12.0) == (0x03, b'\x07'))
check_true('VGH 16 V', last(d.set_gate_voltage, 16.0) == (0x03, b'\x0f'))
check_true('VGH clamps', last(d.set_gate_voltage, 30.0) == (0x03, b'\x17'))
check_true('source POR values', last(d.set_source_voltage, 15.0, 5.0, -15.0) == (0x04, b'\x41\xa8\x32'))
check_true('source table ends', last(d.set_source_voltage, 17.0, 2.4, -17.0) == (0x04, b'\x4b\x8e\x3a'))
check_true('source 8.8 / 9.0 V', last(d.set_source_voltage, 9.0, 8.8, -9.0) == (0x04, b'\x23\xce\x1a'))
check_true('VSH2 9.0 V', last(d.set_source_voltage, 15.0, 9.0, -9.0) == (0x04, b'\x41\x23\x1a'))
check_true('source gap rounds to the nearer end',
           last(d.set_source_voltage, 10.0, 8.95, -9.0) == (0x04, b'\x28\x23\x1a'))
check_true('VSH1 and VSL clamp', last(d.set_source_voltage, 20.0, 5.0, -5.0) == (0x04, b'\x4b\xa8\x1a'))
check_raises('vsh1 < vsh2 rejected', ValueError, lambda: d.set_source_voltage(5.0, 6.0, -15.0))
check_true('VCOM -0.2 V', last(d.set_vcom, -0.2) == (0x2C, b'\x08'))
check_true('VCOM -3.0 V', last(d.set_vcom, -3.0) == (0x2C, b'\x78'))
check_true('VCOM -4.0 V', last(d.set_vcom, -4.0) == (0x2C, b'\xa0'))
check_true('VCOM clamps', last(d.set_vcom, -9.0) == (0x2C, b'\xa0'))
check_true('border', last(d.set_border, 0xC0) == (0x3C, b'\xc0'))
check_true('soft start', last(d.set_soft_start, 1, 2, 3, 4, 5) == (0x0C, b'\x01\x02\x03\x04\x05'))
check_true('external sensor', last(d.set_temperature_sensor, False) == (0x18, b'\x48'))
check_true('internal sensor', last(d.set_temperature_sensor, True) == (0x18, b'\x80'))
check_true('temperature 25 C', last(d.write_temperature, 25.0) == (0x1A, b'\x19\x00'))
check_true('temperature -25 C', last(d.write_temperature, -25.0) == (0x1A, b'\xe7\x00'))
check_true('temperature 0.5 C', last(d.write_temperature, 0.5) == (0x1A, b'\x00\x80'))
check_true('raw command', last(d.send_command, 0x7F) == (0x7F, b''))

check_raises('lut length', ValueError, lambda: d.write_lut(bytes(100)))
conn.events.clear()
d.write_lut(bytes(105))
check_true('lut 105', conn.commands == [(0x32, bytes(105))])
conn.events.clear()
d.refresh()
check_true('user lut: display only, color', conn.commands[0] == (0x22, b'\xc7'))
conn.events.clear()
d.write_lut(bytes(105) + bytes((0x17, 0x41, 0xA8, 0x32, 0x36)))
check_true('lut 110 spreads the trailing bytes',
           conn.commands[1:] == [(0x03, b'\x17'), (0x04, b'\x41\xa8\x32'), (0x2C, b'\x36')])
d.set_update_mode(d.MODE_BW)
conn.events.clear()
d.refresh()
check_true('user lut: display only, B/W', conn.commands[0] == (0x22, b'\xcf'))
d.wake()
conn.events.clear()
d.refresh()
check_true('wake returns to the OTP waveform', conn.commands[0] == (0x22, b'\xff'))

# --- drawing --------------------------------------------------------------
conn, d = make(16, 8)
d.clear(d.RED)
check_true('clear red', d.get_pixel(5, 5) == d.RED)
d.clear()
d.draw_line(0, 0, 7, 7)
check_true('line', d.get_pixel(3, 3) == d.BLACK and d.get_pixel(3, 4) == d.WHITE)
d.clear()
d.draw_rect(1, 1, 4, 4)
check_true('outline rect', d.get_pixel(1, 1) == d.BLACK and d.get_pixel(2, 2) == d.WHITE)
d.draw_rect(1, 1, 4, 4, d.RED, True)
check_true('filled rect', d.get_pixel(2, 2) == d.RED)
d.clear()
d.blit(8, 0, b'\xa0', 4, 1)
check_true('blit', d.get_pixel(8, 0) == d.BLACK and d.get_pixel(9, 0) == d.WHITE
           and d.get_pixel(10, 0) == d.BLACK)

conn.ready = False
check_raises('wait_busy timeout raises', TimeoutError, lambda: d.wait_busy(5))

print('%d passed, %d failed' % (passed, failed))
sys.exit(1 if failed else 0)
