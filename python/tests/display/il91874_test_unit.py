"""Unit test for the IL91874 driver — mocked display connection, no hardware."""

from periph.chips.display.il91874 import IL91874Full, IL91874Minimal
from periph.connection.display_base import WireMode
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


def cmds(conn):
    return [c for c, _ in conn.commands]


# --- initialisation -------------------------------------------------------
conn = DisplayConnectionMock()
d = IL91874Minimal(conn)
check_true('init: reset then wait BUSY_N (active low)',
           conn.events[0] == ('reset',) and conn.events[1] == ('wait_busy', False, 30000))
check_true('init: PSR 0x1F (B/W), TRES 320x300, CDI 0x97',
           conn.commands == [(0x00, b'\x1f'), (0x61, b'\x01\x40\x01\x2c'), (0x50, b'\x97')])

conn = DisplayConnectionMock()
IL91874Minimal(conn, width=200, height=100)
check_true('init: TRES for a smaller panel',
           (0x61, b'\x00\xc8\x00\x64') in conn.commands)

check_raises('odd width', ValueError,
             lambda: IL91874Minimal(DisplayConnectionMock(), width=101))
check_raises('width above 320', ValueError,
             lambda: IL91874Minimal(DisplayConnectionMock(), width=322))
check_raises('height above 300', ValueError,
             lambda: IL91874Minimal(DisplayConnectionMock(), height=301))

bad = DisplayConnectionMock()
bad.ready = False
check_raises('init timeout raises', TimeoutError, lambda: IL91874Minimal(bad))

# --- framebuffer mapping --------------------------------------------------
conn = DisplayConnectionMock()
d = IL91874Full(conn, width=16, height=2)
check_true('white after init', d.get_pixel(0, 0) == IL91874Minimal.WHITE)
d.set_pixel(0, 0, IL91874Minimal.BLACK)
check_true('black pixel', d.get_pixel(0, 0) == IL91874Minimal.BLACK)
check_true('bw byte 0 bit 7 cleared', d._bw[0] == 0x7F)
d.set_pixel(9, 1, IL91874Minimal.RED)
check_true('RED is drawn as black in MODE_KW', d.get_pixel(9, 1) == IL91874Minimal.BLACK and d._red is None)
d.set_pixel(-1, 0)
d.set_pixel(16, 0)
d.set_pixel(0, 2)
check_true('out of range ignored', d.get_pixel(0, 0) == IL91874Minimal.BLACK)
d.set_pixel(0, 0, IL91874Minimal.WHITE)
check_true('white overwrites', d.get_pixel(0, 0) == IL91874Minimal.WHITE)
d.set_mode(IL91874Minimal.MODE_KWR)
d.set_pixel(9, 1, IL91874Minimal.RED)
check_true('red pixel in MODE_KWR', d.get_pixel(9, 1) == IL91874Minimal.RED)
check_true('red plane bit for x=9 (index 3, bit 6)', d._red[3] == 0x40 and d._bw[3] == 0xBF)

# --- show sequence --------------------------------------------------------
conn = DisplayConnectionMock()
d = IL91874Minimal(conn, width=16, height=2)
n = len(conn.events)
d.set_pixel(0, 0, IL91874Minimal.BLACK)
d.show()
tail = conn.events[n:]
check_true('show (KW): DTM1 = OLD = NOT NEW',
           tail[0] == ('command', 0x10, b'') and tail[1] == ('data', b'\x80\x00\x00\x00'))
check_true('show (KW): DTM2 = NEW',
           tail[2] == ('command', 0x13, b'') and tail[3] == ('data', b'\x7f\xff\xff\xff'))
check_true('show: PON wait DRF wait POF wait',
           [t[:2] for t in tail[4:]] == [('command', 0x04), ('wait_busy', False),
                                          ('command', 0x12), ('wait_busy', False),
                                          ('command', 0x02), ('wait_busy', False)])

conn = DisplayConnectionMock()
d = IL91874Full(conn, width=16, height=2)
d.set_mode(IL91874Minimal.MODE_KWR)
d.set_pixel(0, 0, IL91874Minimal.RED)
n = len(conn.events)
d.show()
tail = conn.events[n:]
check_true('show (KWR): DTM1 = B/W plane',
           tail[0] == ('command', 0x10, b'') and tail[1] == ('data', b'\x7f\xff\xff\xff'))
check_true('show (KWR): DTM2 = red plane',
           tail[2] == ('command', 0x13, b'') and tail[3] == ('data', b'\x80\x00\x00\x00'))

conn = DisplayConnectionMock()
d = IL91874Full(conn, width=16, height=2)
d.set_mode(IL91874Minimal.MODE_KWR)
n = len(conn.events)
d.show()
check_true('show (KWR) without red sends zeros', conn.events[n + 3] == ('data', b'\x00\x00\x00\x00'))

# --- sleep / wake ---------------------------------------------------------
conn = DisplayConnectionMock()
d = IL91874Minimal(conn)
d.sleep()
check_true('sleep: DSLP 0xA5 without POF when powered off', conn.commands[-1] == (0x07, b'\xa5')
           and 0x02 not in cmds(conn))
resets = conn.reset_count
conn.ready = True
d.show()
check_true('show after sleep resets and re-initialises', conn.reset_count == resets + 1)

# --- timeouts -------------------------------------------------------------
conn = DisplayConnectionMock()
d = IL91874Minimal(conn, width=16, height=2)
conn.ready = False
check_raises('show timeout raises', TimeoutError, d.show)

# --- settings -------------------------------------------------------------
conn = DisplayConnectionMock()
d = IL91874Full(conn, width=16, height=2)
conn.events.clear()
d.set_mode(IL91874Minimal.MODE_KWR)
check_true('set_mode KWR clears PSR.BWR and writes CDI 0xD7',
           conn.commands[0] == (0x00, b'\x0f') and conn.commands[1] == (0x50, b'\xd7'))
d.set_mode(IL91874Minimal.MODE_KW)
check_true('set_mode KW sets PSR.BWR and writes CDI 0x97',
           conn.commands[2] == (0x00, b'\x1f') and conn.commands[3] == (0x50, b'\x97'))
d.set_flip(True, False)
check_true('set_flip clears SHL, keeps UD', conn.commands[4] == (0x00, b'\x1b'))
d.set_power(10.0, 10.0, 3.0, 16.0)
check_true('set_power layout', conn.commands[5] == (0x01, bytes((0x03, 0x00, 0x26, 0x26, 0x03))))
d.set_power(2.4, 15.0, 5.0, 13.0)
check_true('set_power gate level and clamps', conn.commands[6] == (0x01, bytes((0x03, 0x03, 0x00, 0x2B, 0x0D))))
d.set_power(11.0, 11.0, -3.0)
check_true('set_power negative VSHR sets the sign bit', conn.commands[7] == (0x01, bytes((0x03, 0x00, 0x2B, 0x2B, 0x43))))
d.set_vcom_dc(-1.0)
check_true('set_vcom_dc code', conn.commands[8] == (0x82, b'\x12'))
d.set_osc(0, 60)
d.set_osc(2, 63)
check_true('set_osc POR value', conn.commands[9] == (0x30, b'\x3c'))
check_true('set_osc div 2 / f 63', conn.commands[10] == (0x30, b'\xbf'))
d.set_soft_start(0x17, 0x17, 0x17)
d.set_power_off_delays(5, 10, 40)
d.set_interval(7)
check_true('soft start', conn.commands[11] == (0x06, b'\x17\x17\x17'))
check_true('set_power_off_delays codes', conn.commands[12] == (0x03, b'\x07'))
check_true('set_interval default = 0x97', conn.commands[13] == (0x50, b'\x97'))
d.write_lut(2, bytes(42))
check_true('write_lut sends the table then PSR.REG',
           cmds(conn)[14:16] == [0x22, 0x00] and conn.commands[15][1] == b'\x3b')
check_raises('write_lut table out of range', ValueError, lambda: d.write_lut(5, b''))
check_raises('write_lut length checked', ValueError, lambda: d.write_lut(0, bytes(42)))
d.send_command(0xAB, b'\x01')
check_true('raw command', conn.commands[-1] == (0xAB, b'\x01'))

# --- drawing --------------------------------------------------------------
d.clear(IL91874Minimal.WHITE)
d.draw_line(0, 0, 3, 3)
check_true('line diagonal', all(d.get_pixel(i, i) == IL91874Minimal.BLACK for i in range(4)))
d.draw_rect(4, 0, 4, 2, IL91874Minimal.BLACK, True)
check_true('filled rect', d.get_pixel(4, 0) == IL91874Minimal.BLACK and d.get_pixel(7, 1) == IL91874Minimal.BLACK)
d.clear(IL91874Minimal.WHITE)
d.draw_rect(0, 0, 4, 2)
check_true('outline rect (corners and edges)',
           d.get_pixel(0, 0) == 0 and d.get_pixel(3, 1) == 0 and d.get_pixel(4, 0) == 1)
d.clear(IL91874Minimal.WHITE)
d.blit(8, 0, b'\xa0', 4, 1)
check_true('blit 1010', d.get_pixel(8, 0) == 0 and d.get_pixel(9, 0) == 1
           and d.get_pixel(10, 0) == 0 and d.get_pixel(11, 0) == 1)
d.clear(IL91874Minimal.BLACK)
check_true('clear black', d.get_pixel(5, 1) == IL91874Minimal.BLACK)
d.clear(IL91874Minimal.RED)
check_true('clear red in MODE_KW is black', d.get_pixel(5, 1) == IL91874Minimal.BLACK)
d.set_mode(IL91874Minimal.MODE_KWR)
d.clear(IL91874Minimal.RED)
check_true('clear red in MODE_KWR', d.get_pixel(5, 1) == IL91874Minimal.RED)

# --- partial window -------------------------------------------------------
conn = DisplayConnectionMock()
d = IL91874Full(conn, width=32, height=4)
n = len(conn.events)
d.show_region(9, 1, 6, 2)
tail = conn.events[n:]
win = bytes((0, 8, 0, 1, 0, 8, 0, 2))
check_true('show_region: PON first', tail[0] == ('command', 0x04, b'') and tail[1][0] == 'wait_busy')
check_true('show_region: PDTM1 window widened to byte columns, OLD = NOT NEW',
           tail[2] == ('command', 0x14, win) and tail[3] == ('data', b'\x00') and tail[4] == ('data', b'\x00'))
check_true('show_region: PDTM2 NEW rows',
           tail[5] == ('command', 0x15, win) and tail[6] == ('data', b'\xff') and tail[7] == ('data', b'\xff'))
check_true('show_region: PDRF window', tail[8] == ('command', 0x16, win))
check_true('show_region ends with BUSY wait and POF',
           tail[9][0] == 'wait_busy' and tail[10] == ('command', 0x02, b'') and tail[11][0] == 'wait_busy')
conn = DisplayConnectionMock()
d = IL91874Full(conn, width=32, height=4)
d.show_region(0, 0, 8, 1, data_follow_vcom=True)
check_true('show_region: DFV_EN in PDRF byte 0', (0x16, bytes((0x80, 0, 0, 0, 0, 8, 0, 1))) in conn.commands)
check_raises('show_region empty window', ValueError, lambda: d.show_region(0, 0, 0, 1))
check_raises('show_region outside panel', ValueError, lambda: d.show_region(40, 0, 4, 4))

# --- temperature sensor ---------------------------------------------------
conn = DisplayConnectionMock()
d = IL91874Full(conn, width=16, height=2)
d.set_temperature_sensor(True, -3)
check_true('set_temperature_sensor sends nothing before PON', 0x41 not in cmds(conn))
d.show()
c = cmds(conn)
check_true('TSE is sent right after PON, external offset -3',
           c[c.index(0x04) + 1] == 0x41 and (0x41, b'\x8b') in conn.commands)

# --- wait_busy ------------------------------------------------------------
conn = DisplayConnectionMock()
d = IL91874Full(conn, width=16, height=2)
check_true('wait_busy delegates with BUSY_N polarity', d.wait_busy(10) is True and conn.events[-1] == ('wait_busy', False, 10))

# --- reads ----------------------------------------------------------------
conn = DisplayConnectionMock(WireMode.HALF_DUPLEX_PIN)
d = IL91874Full(conn, width=16, height=2)
conn.queue_read(b'\x05')
check_true('read_status', d.read_status() == 5 and conn.commands[-1][0] == 0x71)
conn.queue_read(b'\xe7\x00')
check_true('read_temperature signed, powers on around the read', d.read_temperature() == -25
           and cmds(conn)[-3:] == [0x04, 0x40, 0x02])
conn.queue_read(b'\x2a')
check_true('read_revision', d.read_revision() == 0x2A and conn.commands[-1][0] == 0x70)
conn.queue_read(b'\x0a')
check_true('read_vcom', abs(d.read_vcom() - (-0.60)) < 1e-9)
conn.queue_read(b'\x00')
check_true('read_low_power true when LPD = 0', d.read_low_power() is True)
conn.queue_read(b'\xff\x11\x22')
check_true('read_otp drops the dummy byte', d.read_otp(2) == b'\x11\x22')

conn = DisplayConnectionMock(WireMode.SIMPLEX)
d = IL91874Full(conn, width=16, height=2)
check_raises('reads fail in SIMPLEX', RuntimeError, d.read_status)

print('%d passed, %d failed' % (passed, failed))
import sys  # noqa: E402
sys.exit(1 if failed else 0)
