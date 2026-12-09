"""Unit test for the IL3820 driver — mocked display connection, no hardware."""

import sys

from periph.chips.display.il3820 import IL3820Full, IL3820Minimal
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
    d = IL3820Full(conn, width=width, height=height)
    conn.events.clear()
    conn.holds.clear()
    return conn, d


UPDATE_OTP = [(0x1A, b'\x19\x00'), (0x22, b'\xff'), (0x20, b'')]


def sync(frame):
    return [(0x4E, b'\x00'), (0x4F, b'\x00\x00'), (0x24, bytes(frame))]


# --- initialisation -------------------------------------------------------
conn = DisplayConnectionMock()
IL3820Minimal(conn)
check_true('init: 10 ms, reset, wait BUSY (active high)',
           conn.events[:3] == [('delay', 10), ('reset',), ('wait_busy', True, 30000)])
check_true('init: command sequence',
           conn.commands == [(0x01, b'\x3f\x01\x00'), (0x03, b'\xea'), (0x04, b'\x0a'),
                             (0x3A, b'\x02'), (0x3B, b'\x08'), (0x3C, b'\x33'), (0x11, b'\x03'),
                             (0x44, b'\x00\x1d'), (0x45, b'\x00\x00\x3f\x01'),
                             (0x4E, b'\x00'), (0x4F, b'\x00\x00')])
check_true('init: no software reset', all(c[0] != 0x12 for c in conn.commands))
check_true('init: every command holds CS', all(conn.holds))

conn = DisplayConnectionMock()
IL3820Minimal(conn, width=128, height=296)
check_true('128 x 296 uses a 16-byte stride',
           (0x44, b'\x00\x0f') in conn.commands and (0x45, b'\x00\x00\x27\x01') in conn.commands)

check_raises('width zero', ValueError, lambda: IL3820Minimal(DisplayConnectionMock(), width=0))
check_raises('width above 240', ValueError,
             lambda: IL3820Minimal(DisplayConnectionMock(), width=241))
check_raises('height below 16', ValueError,
             lambda: IL3820Minimal(DisplayConnectionMock(), height=15))
check_raises('height above 320', ValueError,
             lambda: IL3820Minimal(DisplayConnectionMock(), height=321))

bad = DisplayConnectionMock()
bad.ready = False
check_raises('init timeout raises', TimeoutError, lambda: IL3820Minimal(bad))

# --- framebuffer mapping --------------------------------------------------
conn, d = make()
check_true('white after init', d.get_pixel(0, 0) == d.WHITE)
d.set_pixel(0, 0)
d.set_pixel(9, 1)
check_true('black pixels', d.get_pixel(0, 0) == d.BLACK and d._fb[0] == 0x7F and d._fb[3] == 0xBF)
d.set_pixel(16, 0)
d.set_pixel(0, -1)
check_true('out of range ignored', d._fb[1] == 0xFF)

# --- show -----------------------------------------------------------------
fb = bytearray(b'\xff' * 32)
fb[0] = 0x7F
fb[3] = 0xBF
d.show()
check_true('show: counters, RAM, OTP waveform, history sync',
           conn.commands == [(0x4E, b'\x00'), (0x4F, b'\x00\x00'), (0x24, bytes(fb))]
           + UPDATE_OTP + sync(fb))
check_true('show: one BUSY wait after the activation',
           [e for e in conn.events if e[0] == 'wait_busy'] == [('wait_busy', True, 30000)])
check_true('show: every command holds CS', all(conn.holds))

conn, d = make()
d.refresh()
check_true('refresh: temperature, OTP waveform, history sync, no RAM write first',
           conn.commands == UPDATE_OTP + sync(b'\xff' * 32))

# --- region ---------------------------------------------------------------
conn, d = make(32, 16)
d.set_pixel(8, 1)
d.show_region(9, 1, 3, 2)
frame = bytearray(b'\xff' * 64)
frame[5] = 0x7F
check_true('show_region: byte-aligned window, rows, restore, update, sync',
           conn.commands == [(0x44, b'\x01\x01'), (0x45, b'\x01\x00\x02\x00'),
                             (0x4E, b'\x01'), (0x4F, b'\x01\x00'), (0x24, b'\x7f\xff'),
                             (0x44, b'\x00\x03'), (0x45, b'\x00\x00\x0f\x00')]
           + UPDATE_OTP + sync(frame))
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
check_true('flip: framebuffer unchanged', d._fb[0] == 0x7F)

# --- sleep / wake ---------------------------------------------------------
conn, d = make()
d.sleep()
check_true('deep sleep', conn.commands == [(0x10, b'\x01')] and conn.events[-1][0] == 'command')
conn.events.clear()
d.show()
check_true('show after sleep resets and re-initialises', conn.reset_count == 1)
d.sleep()
conn.events.clear()
d.wake()
check_true('wake resets and re-initialises', conn.reset_count == 1 and (0x01, b'\x0f\x00\x00') in conn.commands)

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
check_true('VGH/VGL POR', last(d.set_gate_voltage, 22.0, -20.0) == (0x03, b'\xea'))
check_true('VGH/VGL minimum', last(d.set_gate_voltage, 15.0, -15.0) == (0x03, b'\x00'))
check_true('VGH 21 V / VGL -18 V', last(d.set_gate_voltage, 21.0, -18.0) == (0x03, b'\xc6'))
check_true('VGH/VGL clamp', last(d.set_gate_voltage, 30.0, -30.0) == (0x03, b'\xea'))
check_true('VSH 15 V', last(d.set_source_voltage, 15.0) == (0x04, b'\x0a'))
check_true('VSH 10 V', last(d.set_source_voltage, 10.0) == (0x04, b'\x00'))
check_true('VSH 17 V', last(d.set_source_voltage, 17.0) == (0x04, b'\x0e'))
check_true('VSH clamps', last(d.set_source_voltage, 20.0) == (0x04, b'\x0e'))
check_true('VCOM raw', last(d.set_vcom, 0x55) == (0x2C, b'\x55'))
check_true('border', last(d.set_border, 0xC0) == (0x3C, b'\xc0'))
check_true('soft start', last(d.set_soft_start, 0xCF, 0xCE, 0x8D) == (0x0C, b'\xcf\xce\x8d'))
check_true('non-overlap 10', last(d.set_non_overlap, 10) == (0x0B, b'\x05'))
check_true('non-overlap 4', last(d.set_non_overlap, 4) == (0x0B, b'\x02'))
check_true('non-overlap clamps', last(d.set_non_overlap, 40) == (0x0B, b'\x0e'))
conn.events.clear()
d.set_frame_timing(22, 8)
check_true('frame timing', conn.commands == [(0x3A, b'\x16'), (0x3B, b'\x08')])
check_true('initial update option', last(d.set_initial_update, 2, True, 1) == (0x21, b'\x92'))
check_true('initial update default bypass', last(d.set_initial_update, 1) == (0x21, b'\x01'))
check_true('raw command', last(d.send_command, 0xFF) == (0xFF, b''))

# --- temperature / waveform ------------------------------------------------
frame = b'\xff' * 32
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
check_true('external sensor: 0x1D and a wait instead of 0x1A',
           conn.commands == [(0x1D, b''), (0x22, b'\xff'), (0x20, b'')] + sync(frame)
           and conn.events[1] == ('wait_busy', True, 30000))
d.use_external_sensor(False)
d.set_initial_display(False)
conn.events.clear()
d.refresh()
check_true('no initial display: 0xF7',
           conn.commands == [(0x1A, b'\x19\x00'), (0x22, b'\xf7'), (0x20, b'')] + sync(frame))
d.set_initial_display(True)

check_raises('lut length', ValueError, lambda: d.write_lut(bytes(70)))
conn.events.clear()
d.write_lut(bytes(30))
check_true('lut 30', conn.commands == [(0x32, bytes(30))])
conn.events.clear()
d.refresh()
check_true('user lut: clock/CP on, initial + pattern, power down, three waits',
           conn.commands == [(0x22, b'\xc0'), (0x20, b''), (0x22, b'\x0c'), (0x20, b''),
                             (0x22, b'\x03'), (0x20, b'')] + sync(frame)
           and len([e for e in conn.events if e[0] == 'wait_busy']) == 3)
d.set_initial_display(False)
conn.events.clear()
d.refresh()
check_true('user lut without initial display: 0x04', (0x22, b'\x04') in conn.commands)
d.set_initial_display(True)
conn.events.clear()
d.wake()
check_true('wake sends the user waveform and update control again',
           (0x32, bytes(30)) in conn.commands and (0x21, b'\x01') in conn.commands)
d.use_otp_waveform()
conn.events.clear()
d.refresh()
check_true('use_otp_waveform returns to the OTP waveform', conn.commands == UPDATE_OTP + sync(frame))

# --- drawing --------------------------------------------------------------
conn, d = make(16, 16)
d.clear(d.BLACK)
check_true('clear black', d.get_pixel(5, 5) == d.BLACK)
d.clear()
d.draw_line(0, 0, 7, 7)
check_true('line', d.get_pixel(3, 3) == d.BLACK and d.get_pixel(3, 4) == d.WHITE)
d.clear()
d.draw_rect(1, 1, 4, 4)
check_true('outline rect', d.get_pixel(1, 1) == d.BLACK and d.get_pixel(2, 2) == d.WHITE)
d.draw_rect(1, 1, 4, 4, d.BLACK, True)
check_true('filled rect', d.get_pixel(2, 2) == d.BLACK)
d.clear()
d.blit(8, 0, b'\xa0', 4, 1)
check_true('blit', d.get_pixel(8, 0) == d.BLACK and d.get_pixel(9, 0) == d.WHITE
           and d.get_pixel(10, 0) == d.BLACK)

conn.ready = False
check_raises('wait_busy timeout raises', TimeoutError, lambda: d.wait_busy(5))

print('%d passed, %d failed' % (passed, failed))
sys.exit(1 if failed else 0)
