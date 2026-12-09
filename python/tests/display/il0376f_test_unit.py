"""Unit test for the IL0376F driver — mocked display connection, no hardware."""

from periph.chips.display.il0376f import IL0376FFull, IL0376FMinimal
from periph.connection.display_base import WireMode
from periph.connection.display_mock import DisplayConnectionMock

passed = 0
failed = 0

# A recognisable test waveform: eight 15-byte LUTs, LUT i filled with i + 1
LUTS = tuple(bytes((i + 1,)) * 15 for i in range(8))
WAVEFORM = b''.join(LUTS)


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


def cmds(conn):
    return [c for c, _ in conn.commands]


# --- initialisation -------------------------------------------------------
conn = DisplayConnectionMock()
d = IL0376FMinimal(conn, WAVEFORM)
check_true('init: reset then wait BUSY_N (active low)',
           conn.events[0] == ('reset',) and conn.events[1] == ('wait_busy', False, 30000))
check_true('init: PSR 0xDF, PWR, TRES 200x300, CDI 0x17, TSE 0x80',
           conn.commands[:5] == [(0x00, b'\xdf'), (0x01, b'\x0f\x00\x08\x08'),
                                 (0x61, b'\xc8\x01\x2c'), (0x50, b'\x17'), (0x41, b'\x80')])
check_true('init: eight LUTs 0x20..0x27 follow', conn.commands[5:] == [(0x20 + i, LUTS[i]) for i in range(8)])

conn = DisplayConnectionMock()
IL0376FMinimal(conn, LUTS, width=200, height=200)
check_true('init: TRES for a smaller panel, LUTs as a tuple', (0x61, b'\xc8\x00\xc8') in conn.commands
           and (0x27, LUTS[7]) in conn.commands)

check_raises('odd width', ValueError, lambda: IL0376FMinimal(DisplayConnectionMock(), WAVEFORM, width=101))
check_raises('width above 200', ValueError, lambda: IL0376FMinimal(DisplayConnectionMock(), WAVEFORM, width=202))
check_raises('height above 300', ValueError, lambda: IL0376FMinimal(DisplayConnectionMock(), WAVEFORM, height=301))
check_raises('waveform length', ValueError, lambda: IL0376FMinimal(DisplayConnectionMock(), bytes(119)))
check_raises('waveform LUT length', ValueError, lambda: IL0376FMinimal(DisplayConnectionMock(), LUTS[:7] + (bytes(14),)))

bad = DisplayConnectionMock()
bad.ready = False
check_raises('init timeout raises', TimeoutError, lambda: IL0376FMinimal(bad, WAVEFORM))

# --- framebuffer mapping --------------------------------------------------
conn = DisplayConnectionMock()
d = IL0376FFull(conn, WAVEFORM, width=16, height=2)
check_true('white after init', d.get_pixel(0, 0) == IL0376FMinimal.WHITE)
d.set_pixel(0, 0, IL0376FMinimal.BLACK)
check_true('black pixel', d.get_pixel(0, 0) == IL0376FMinimal.BLACK)
check_true('bw byte 0 = 0x3F (pixel 1 in D7:D6)', d._bw[0] == 0x3F)
d.set_pixel(1, 0, IL0376FMinimal.GRAY1)
d.set_pixel(2, 0, IL0376FMinimal.GRAY2)
check_true('gray levels in D5:D4 / D3:D2', d._bw[0] == 0x1B and d.get_pixel(1, 0) == 1 and d.get_pixel(2, 0) == 2)
d.set_pixel(9, 1, IL0376FMinimal.RED)
check_true('RED is drawn as black in MODE_KW', d.get_pixel(9, 1) == IL0376FMinimal.BLACK and d._red is None)
d.set_pixel(-1, 0)
d.set_pixel(16, 0)
d.set_pixel(0, 2)
check_true('out of range ignored', d.get_pixel(0, 0) == IL0376FMinimal.BLACK)
d.set_pixel(0, 0, IL0376FMinimal.WHITE)
check_true('white overwrites', d.get_pixel(0, 0) == IL0376FMinimal.WHITE)
d.set_mode(IL0376FMinimal.MODE_KWR)
d.set_pixel(9, 1, IL0376FMinimal.RED)
check_true('red pixel in MODE_KWR', d.get_pixel(9, 1) == IL0376FMinimal.RED)
check_true('red plane bit (row 1, byte 1, bit 6), white under red',
           d._red[3] == 0x40 and d._bw[4 + 2] == 0xFF)
d.set_pixel(9, 1, IL0376FMinimal.BLACK)
check_true('drawing over red clears the red bit', d._red[3] == 0 and d.get_pixel(9, 1) == IL0376FMinimal.BLACK)

# --- show sequence --------------------------------------------------------
conn = DisplayConnectionMock()
d = IL0376FMinimal(conn, WAVEFORM, width=16, height=2)
n = len(conn.events)
d.set_pixel(0, 0, IL0376FMinimal.BLACK)
d.show()
tail = conn.events[n:]
check_true('show: DTM1 = 2 bpp plane',
           tail[0] == ('command', 0x10, b'') and tail[1] == ('data', b'\x3f\xff\xff\xff\xff\xff\xff\xff'))
check_true('show: DTM2 = zeros without red',
           tail[2] == ('command', 0x13, b'') and tail[3] == ('data', b'\x00\x00\x00\x00'))
check_true('show: PON wait DRF wait POF wait',
           [t[:2] for t in tail[4:]] == [('command', 0x04), ('wait_busy', False),
                                          ('command', 0x12), ('wait_busy', False),
                                          ('command', 0x02), ('wait_busy', False)])

conn = DisplayConnectionMock()
d = IL0376FFull(conn, WAVEFORM, width=16, height=2)
d.set_mode(IL0376FMinimal.MODE_KWR)
d.set_pixel(0, 0, IL0376FMinimal.RED)
n = len(conn.events)
d.show()
tail = conn.events[n:]
check_true('show (KWR): DTM1 white under red',
           tail[0] == ('command', 0x10, b'') and tail[1] == ('data', b'\xff' * 8))
check_true('show (KWR): DTM2 = red plane',
           tail[2] == ('command', 0x13, b'') and tail[3] == ('data', b'\x80\x00\x00\x00'))

conn = DisplayConnectionMock()
d = IL0376FFull(conn, WAVEFORM, width=16, height=2)
d.set_interval(7, False, 0)
d.set_pixel(0, 0, IL0376FMinimal.BLACK)
n = len(conn.events)
d.show()
check_true('DDX = 0 inverts the black/white stream', conn.events[n + 1] == ('data', b'\xc0\x00\x00\x00\x00\x00\x00\x00'))

# --- sleep / wake ---------------------------------------------------------
conn = DisplayConnectionMock()
d = IL0376FMinimal(conn, WAVEFORM)
d.sleep()
check_true('sleep without power-on sends nothing', conn.commands[-1][0] == 0x27 and 0x02 not in cmds(conn))
resets = conn.reset_count
d.show()
check_true('show after sleep resets and re-initialises (LUTs rewritten)',
           conn.reset_count == resets + 1 and cmds(conn).count(0x20) == 2)

# --- timeouts -------------------------------------------------------------
conn = DisplayConnectionMock()
d = IL0376FMinimal(conn, WAVEFORM, width=16, height=2)
conn.ready = False
check_raises('show timeout raises', TimeoutError, d.show)

# --- settings -------------------------------------------------------------
conn = DisplayConnectionMock()
d = IL0376FFull(conn, WAVEFORM, width=16, height=2)
conn.events.clear()
d.set_mode(IL0376FMinimal.MODE_KWR)
check_true('set_mode KWR clears PSR.KWR', conn.commands[0] == (0x00, b'\xcf'))
d.set_mode(IL0376FMinimal.MODE_KW)
check_true('set_mode KW sets PSR.KWR', conn.commands[1] == (0x00, b'\xdf'))
d.set_flip(True, False)
check_true('set_flip clears SHL, keeps UD', conn.commands[2] == (0x00, b'\xdb'))
d.set_flip(False, True)
check_true('set_flip clears UD', conn.commands[3] == (0x00, b'\xd7'))
d.set_power(3, 20, 4.0, -4.0)
check_true('set_power default layout', conn.commands[4] == (0x01, b'\x0f\x00\x08\x08'))
d.set_power(0, 17, 8.0, -2.4)
check_true('set_power gate level and range', conn.commands[5] == (0x01, bytes((0x03, 0x03, 0x1C, 0x00))))
d.set_power(2, 18, 2.4, -8.0)
check_true('set_power RVSHLS = 2', conn.commands[6] == (0x01, bytes((0x0B, 0x02, 0x00, 0x1C))))
d.set_vcom_dc(-1.0)
check_true('set_vcom_dc code', conn.commands[7] == (0x82, b'\x0a'))
d.set_vcom_dc(-9.0)
check_true('set_vcom_dc clamps at -6.3 V', conn.commands[8] == (0x82, b'\x3f'))
d.set_frame_rate(50)
d.set_frame_rate(137)
d.set_frame_rate(3)
check_true('set_frame_rate 50 Hz = M5 N2', conn.commands[9] == (0x30, b'\x2a'))
check_true('set_frame_rate 137 Hz = M7 N1, 3 Hz = M1 N6',
           conn.commands[10] == (0x30, b'\x39') and conn.commands[11] == (0x30, b'\x0e'))
d.set_soft_start(0x17, 0x17, 0x17)
check_true('soft start', conn.commands[12] == (0x06, b'\x17\x17\x17'))
d.set_interval(7)
d.set_interval(2, True, 1)
check_true('set_interval default = 0x17, border floating = 0x32',
           conn.commands[13] == (0x50, b'\x17') and conn.commands[14] == (0x50, b'\x32'))
d.set_temperature_sensor(False)
check_true('set_temperature_sensor internal = 0x00', conn.commands[15] == (0x41, b'\x00'))
new = tuple(bytes((0x40 + i,)) * 15 for i in range(8))
d.set_waveform(new)
check_true('set_waveform writes all eight LUTs', conn.commands[16:24] == [(0x20 + i, new[i]) for i in range(8)])
check_raises('set_waveform length checked', ValueError, lambda: d.set_waveform(bytes(10)))
d.send_command(0xAB, b'\x01')
check_true('raw command', conn.commands[-1] == (0xAB, b'\x01'))
resets = conn.reset_count
d.wake()
check_true('wake keeps the settings and the new waveform',
           conn.reset_count == resets + 1 and (0x20, new[0]) in conn.commands[24:]
           and (0x41, b'\x00') in conn.commands[24:] and (0x50, b'\x32') in conn.commands[24:])

# --- drawing --------------------------------------------------------------
d.clear(IL0376FMinimal.WHITE)
d.draw_line(0, 0, 3, 3)
check_true('line diagonal', all(d.get_pixel(i, i) == IL0376FMinimal.BLACK for i in range(4)))
d.draw_rect(4, 0, 4, 2, IL0376FMinimal.GRAY1, True)
check_true('filled rect', d.get_pixel(4, 0) == IL0376FMinimal.GRAY1 and d.get_pixel(7, 1) == IL0376FMinimal.GRAY1)
d.clear(IL0376FMinimal.WHITE)
d.draw_rect(0, 0, 4, 2)
check_true('outline rect (corners and edges)',
           d.get_pixel(0, 0) == 0 and d.get_pixel(3, 1) == 0 and d.get_pixel(4, 0) == 3)
d.clear(IL0376FMinimal.WHITE)
d.blit(8, 0, b'\xa0', 4, 1)
check_true('blit 1010', d.get_pixel(8, 0) == 0 and d.get_pixel(9, 0) == 3
           and d.get_pixel(10, 0) == 0 and d.get_pixel(11, 0) == 3)
d.clear(IL0376FMinimal.BLACK)
check_true('clear black', d.get_pixel(5, 1) == IL0376FMinimal.BLACK)
d.clear(IL0376FMinimal.GRAY2)
check_true('clear gray2', d.get_pixel(5, 1) == IL0376FMinimal.GRAY2 and d._bw[0] == 0xAA)
d.clear(IL0376FMinimal.RED)
check_true('clear red in MODE_KW is black', d.get_pixel(5, 1) == IL0376FMinimal.BLACK)
d.set_mode(IL0376FMinimal.MODE_KWR)
d.clear(IL0376FMinimal.RED)
check_true('clear red in MODE_KWR', d.get_pixel(5, 1) == IL0376FMinimal.RED)

# --- wait_busy ------------------------------------------------------------
conn = DisplayConnectionMock()
d = IL0376FFull(conn, WAVEFORM, width=16, height=2)
check_true('wait_busy delegates with BUSY_N polarity', d.wait_busy(10) is True and conn.events[-1] == ('wait_busy', False, 10))

# --- reads ----------------------------------------------------------------
conn = DisplayConnectionMock(WireMode.HALF_DUPLEX_PIN)
d = IL0376FFull(conn, WAVEFORM, width=16, height=2)
conn.queue_read(b'\x05')
check_true('read_status', d.read_status() == 5 and conn.commands[-1][0] == 0x71)
conn.queue_read(b'\xe7\x00')
check_true('read_temperature (external, signed), powers on around the read', d.read_temperature() == -25
           and cmds(conn)[-3:] == [0x04, 0x40, 0x02])
conn.queue_read(b'\x19\x00')
check_true('read_temperature external positive', d.read_temperature() == 25)
d.set_temperature_sensor(False)
conn.queue_read(b'\x1b\x00')
check_true('read_temperature internal = TS[3:0]', d.read_temperature() == 0x0B)
conn.queue_read(b'\x2a')
check_true('read_revision', d.read_revision() == 0x2A and conn.commands[-1][0] == 0x70)
conn.queue_read(b'\x14')
check_true('read_vcom', abs(d.read_vcom() - (-2.0)) < 1e-9)
conn.queue_read(b'\x00')
check_true('read_low_power true when LPD = 0', d.read_low_power() is True)
conn.queue_read(b'\x01')
check_true('read_low_power false when LPD = 1', d.read_low_power() is False)

conn = DisplayConnectionMock(WireMode.SIMPLEX)
d = IL0376FFull(conn, WAVEFORM, width=16, height=2)
check_raises('reads fail in SIMPLEX', RuntimeError, d.read_status)

print('%d passed, %d failed' % (passed, failed))
import sys  # noqa: E402
sys.exit(1 if failed else 0)
