"""Unit test for the SSD1675A driver — mocked display connection, no hardware."""

import sys

from periph.chips.display.ssd1675a import SSD1675AFull, SSD1675AMinimal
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


def make(width=16, height=16):
    conn = DisplayConnectionMock()
    d = SSD1675AFull(conn, width=width, height=height)
    conn.events.clear()
    conn.holds.clear()
    return conn, d


UPDATE_OTP = [(0x1A, b'\x19\x00'), (0x22, b'\x90'), (0x20, b''), (0x22, b'\xc7'), (0x20, b'')]

# --- initialisation -------------------------------------------------------
conn = DisplayConnectionMock()
SSD1675AMinimal(conn)
check_true('init: 10 ms, reset, wait BUSY (active high)',
           conn.events[:3] == [('delay', 10), ('reset',), ('wait_busy', True, 30000)])
check_true('init: SWRESET then wait',
           conn.events[3:5] == [('command', 0x12, b''), ('wait_busy', True, 30000)])
check_true('init: command sequence',
           conn.commands == [(0x12, b''), (0x74, b'\x54'), (0x7E, b'\x3b'),
                             (0x01, b'\x27\x01\x00'), (0x3A, b'\x30'), (0x3B, b'\x0a'),
                             (0x3C, b'\x05'), (0x11, b'\x03'), (0x44, b'\x00\x13'),
                             (0x45, b'\x00\x00\x27\x01'), (0x4E, b'\x00'), (0x4F, b'\x00\x00')])
check_true('init: ends with a BUSY wait', conn.events[-1] == ('wait_busy', True, 30000))
check_true('init: every command holds CS', all(conn.holds))

conn = DisplayConnectionMock()
SSD1675AMinimal(conn, width=122, height=250)
check_true('122 x 250 uses a 16-byte stride',
           (0x44, b'\x00\x0f') in conn.commands and (0x45, b'\x00\x00\xf9\x00') in conn.commands)

check_raises('width zero', ValueError, lambda: SSD1675AMinimal(DisplayConnectionMock(), width=0))
check_raises('width above 160', ValueError,
             lambda: SSD1675AMinimal(DisplayConnectionMock(), width=161))
check_raises('height below 16', ValueError,
             lambda: SSD1675AMinimal(DisplayConnectionMock(), height=15))
check_raises('height above 296', ValueError,
             lambda: SSD1675AMinimal(DisplayConnectionMock(), height=297))

bad = DisplayConnectionMock()
bad.ready = False
check_raises('init timeout raises', TimeoutError, lambda: SSD1675AMinimal(bad))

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
bw = bytearray(b'\xff' * 32)
bw[0] = 0x7F
bw[3] = 0xBF
red = bytearray(32)
red[3] = 0x40
d.show()
check_true('show: counters, BW plane, counters, red plane, OTP waveform, display',
           conn.commands == [(0x4E, b'\x00'), (0x4F, b'\x00\x00'), (0x24, bytes(bw)),
                             (0x4E, b'\x00'), (0x4F, b'\x00\x00'), (0x26, bytes(red))] + UPDATE_OTP)
check_true('show: waits after each activation',
           [e for e in conn.events if e[0] == 'wait_busy'] == [('wait_busy', True, 30000)] * 2)
check_true('show: every command holds CS', all(conn.holds))

conn, d = make()
d.show()
check_true('show without red streams zeros', (0x26, bytes(32)) in conn.commands)

conn, d = make()
d.refresh()
check_true('refresh: temperature, OTP waveform, display only', conn.commands == UPDATE_OTP)

# --- region ---------------------------------------------------------------
conn, d = make(32, 16)
d.set_pixel(8, 1)
d.show_region(9, 1, 3, 2)
check_true('show_region: byte-aligned window, rows, restore',
           conn.commands == [(0x44, b'\x01\x01'), (0x45, b'\x01\x00\x02\x00'),
                             (0x4E, b'\x01'), (0x4F, b'\x01\x00'), (0x24, b'\x7f\xff'),
                             (0x4E, b'\x01'), (0x4F, b'\x01\x00'), (0x26, b'\x00\x00'),
                             (0x44, b'\x00\x03'), (0x45, b'\x00\x00\x0f\x00')] + UPDATE_OTP)
check_raises('empty region', ValueError, lambda: d.show_region(0, 0, 0, 1))
check_raises('region outside the panel', ValueError, lambda: d.show_region(32, 0, 8, 1))

# --- flip -----------------------------------------------------------------
conn, d = make()
d.set_flip(True, True)
check_true('flip: data entry, window and counters reversed',
           conn.commands == [(0x11, b'\x00'), (0x44, b'\x01\x00'), (0x45, b'\x0f\x00\x00\x00'),
                             (0x4E, b'\x01'), (0x4F, b'\x0f\x00')])
d.set_pixel(0, 0)
conn.events.clear()
d.show()
check_true('flip: bytes are bit-reversed', (0x24, b'\xfe' + b'\xff' * 31) in conn.commands)
check_true('flip: framebuffer unchanged', d._bw[0] == 0x7F)

# --- sleep / wake ---------------------------------------------------------
conn, d = make()
d.sleep()
check_true('sleep mode 1', conn.commands == [(0x10, b'\x01')] and conn.events[-1][0] == 'command')
d.sleep(retain_ram=False)
check_true('sleep mode 2', conn.commands[-1] == (0x10, b'\x03'))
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


conn.events.clear()
d.set_gate_scan(True, False, True)
check_true('gate scan', conn.commands == [(0x01, b'\x0f\x00\x05'), (0x0F, b'\x00\x00')])
conn.events.clear()
d.set_gate_scan(False, False, False, 5)
check_true('gate scan start', conn.commands == [(0x01, b'\x0f\x00\x00'), (0x0F, b'\x05\x00')])
check_true('VGH 21 V', last(d.set_gate_voltage, 21.0) == (0x03, b'\x19'))
check_true('VGH 10 V', last(d.set_gate_voltage, 10.0) == (0x03, b'\x03'))
check_true('VGH clamps', last(d.set_gate_voltage, 30.0) == (0x03, b'\x19'))
check_true('source POR values', last(d.set_source_voltage, 15.0, 5.0, -15.0) == (0x04, b'\x41\xa8\x32'))
check_true('source table ends', last(d.set_source_voltage, 18.0, 2.4, -18.0) == (0x04, b'\x50\x8e\x3e'))
check_true('source 8.8 / 9.0 V', last(d.set_source_voltage, 9.0, 8.8, -9.0) == (0x04, b'\x23\xce\x1a'))
check_true('source gap rounds to the nearer end',
           last(d.set_source_voltage, 8.95, 8.85, -9.0) == (0x04, b'\x23\xce\x1a'))
check_true('VCOM -0.2 V', last(d.set_vcom, -0.2) == (0x2C, b'\x08'))
check_true('VCOM -1.0 V', last(d.set_vcom, -1.0) == (0x2C, b'\x28'))
check_true('VCOM -3.0 V', last(d.set_vcom, -3.0) == (0x2C, b'\x78'))
check_true('border', last(d.set_border, 0xC0) == (0x3C, b'\xc0'))
check_true('soft start', last(d.set_soft_start, 1, 2, 3, 4) == (0x0C, b'\x01\x02\x03\x04'))
conn.events.clear()
d.set_frame_timing(48, 10)
check_true('frame timing', conn.commands == [(0x3A, b'\x30'), (0x3B, b'\x0a')])
check_true('raw command', last(d.send_command, 0x7F) == (0x7F, b''))

# --- temperature / waveform ------------------------------------------------
conn.events.clear()
d.set_temperature(-25.0)
check_true('set_temperature sends nothing', conn.commands == [])
conn.events.clear()
d.refresh()
check_true('temperature -25 C', conn.commands[0] == (0x1A, b'\xe7\x00'))
d.set_temperature(0.5)
conn.events.clear()
d.refresh()
check_true('temperature 0.5 C', conn.commands[0] == (0x1A, b'\x00\x80'))
d.set_temperature(25.0)
d.use_external_sensor(True)
conn.events.clear()
d.refresh()
check_true('external sensor: 0xB0 instead of 0x1A + 0x90',
           conn.commands == [(0x22, b'\xb0'), (0x20, b''), (0x22, b'\xc7'), (0x20, b'')])
d.use_external_sensor(False)

check_raises('lut length', ValueError, lambda: d.write_lut(bytes(100)))
conn.events.clear()
d.write_lut(bytes(70))
check_true('lut 70', conn.commands == [(0x32, bytes(70))])
conn.events.clear()
d.refresh()
check_true('user lut: display only', conn.commands == [(0x22, b'\xc7'), (0x20, b'')])
conn.events.clear()
d.write_lut(bytes(70) + bytes((0x17, 0x41, 0xAC, 0x32, 0x1B, 0x07)))
check_true('lut 76 spreads the trailing bytes',
           conn.commands == [(0x32, bytes(70)), (0x03, b'\x17'), (0x04, b'\x41\xac\x32'),
                             (0x3A, b'\x1b'), (0x3B, b'\x07')])
conn.events.clear()
d.wake()
check_true('wake sends the user waveform again', (0x32, bytes(70)) in conn.commands)
d.use_otp_waveform()
conn.events.clear()
d.refresh()
check_true('use_otp_waveform returns to the OTP waveform', conn.commands == UPDATE_OTP)

# --- drawing --------------------------------------------------------------
conn, d = make(16, 16)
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
