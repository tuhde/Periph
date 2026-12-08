import sys

from periph.connection.hub75_mock import HUB75ConnectionMock
from periph.chips.led.hub75_panel import HUB75PanelMinimal, HUB75PanelFull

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


def check_raises(label, fn, exc=ValueError):
    try:
        fn()
    except exc:
        check_true(label, True)
    else:
        check_true(label, False)


def lit(connection):
    """(frame_x, frame_y) of the non-black pixels of the last submitted frame."""
    frame = connection.frames[-1]
    return [((i // 3) % connection.columns, (i // 3) // connection.columns)
            for i in range(0, len(frame), 3) if any(frame[i:i + 3])]


def panel(**kwargs):
    connection = HUB75ConnectionMock()
    return connection, HUB75PanelFull(connection, **kwargs)


# --- Minimal ---
connection = HUB75ConnectionMock()
minimal = HUB75PanelMinimal(connection)
check_true('init_starts_64x32', connection.columns == 64 and connection.rows == 32)
check_true('init_black_without_a_frame', connection.frames == [] and not any(connection.planes))
minimal.fill(10, 20, 30)
check_true('fill', connection.frames[-1] == bytes((10, 20, 30)) * 2048)
minimal.fill(-5, 300, 7)
check_true('fill_clamps', connection.frames[-1][:3] == bytes((0, 255, 7)))
minimal.off()
check_true('off', connection.frames[-1] == bytes(6144))

# --- mapping test vectors of the spec (width 64, height 32) ---
vectors = (
    (dict(panels_x=2), (0, 0), 1, (0, 0)),
    (dict(panels_x=2), (127, 31), 0, (127, 31)),
    (dict(panels_x=2, chain_start='top_left'), (0, 0), 0, (127, 31)),
    (dict(panels_x=2, panels_y=2, chain_order='serpentine'), (0, 0), 1, (128, 0)),
    (dict(panels_x=2, panels_y=2, chain_order='serpentine'), (127, 0), 0, (255, 0)),
    (dict(panels_x=2, panels_y=2, chain_order='serpentine'), (0, 32), 2, (127, 31)),
    (dict(panels_x=2, panels_y=2, chain_order='serpentine'), (127, 63), 3, (0, 0)),
    (dict(panels_x=2, panels_y=2), (0, 32), 3, (0, 0)),
    (dict(rotation=90), (0, 0), 0, (63, 0)),
    (dict(rotation=90), (31, 63), 0, (0, 31)),
)
for index, (settings, (x, y), n, expected) in enumerate(vectors):
    connection, full = panel(**settings)
    full.set_pixel(x, y, 1, 2, 3)
    full.show()
    chain = settings.get('panels_x', 1) * settings.get('panels_y', 1)
    check_true('vector_%d_position' % index, lit(connection) == [expected])
    check_true('vector_%d_chain_position' % index,
               chain - 1 - lit(connection)[0][0] // 64 == n)

# --- every arrangement is one-to-one ---
ok = True
for start in ('top_right', 'top_left', 'bottom_right', 'bottom_left'):
    for order in ('progressive', 'serpentine'):
        for rotation in (0, 90, 180, 270):
            connection, full = panel(width=8, height=16, panels_x=3, panels_y=2,
                                     chain_start=start, chain_order=order, rotation=rotation)
            offsets = set(full._offset(x, y) for y in range(full.height)
                          for x in range(full.width))
            ok = ok and len(offsets) == 8 * 16 * 6 and max(offsets) == len(full._buffer) - 3
check_true('mapping_one_to_one', ok)

# --- canvas size ---
connection, full = panel(panels_x=3, panels_y=2)
check_true('canvas_size', (full.width, full.height) == (192, 64))
connection, full = panel(panels_x=3, panels_y=2, rotation=270)
check_true('canvas_size_rotated', (full.width, full.height) == (64, 192))

# --- drawing ---
connection, full = panel()
frames = len(connection.frames)
full.set_pixel(3, 4, 9, 8, 7)
check_true('drawing_does_not_show', len(connection.frames) == frames)
check_true('get_pixel', full.get_pixel(3, 4) == (9, 8, 7))
full.set_pixel(64, 0, 1, 1, 1)
full.set_pixel(-1, 0, 1, 1, 1)
check_true('outside_ignored', full.get_pixel(64, 0) == (0, 0, 0) and
           full.get_pixel(-1, 0) == (0, 0, 0) and full._buffer.count(0) == 6141)

full.off()
full.fill_rect(-2, 30, 4, 10, 5, 5, 5)
full.show()
check_true('fill_rect_clipped', sorted(lit(connection)) == [(0, 30), (0, 31), (1, 30), (1, 31)])

full.off()
image = bytes(range(1, 13))
full.blit(-1, 31, 2, 2, image)
check_true('blit_clipped', full.get_pixel(0, 31) == (4, 5, 6) and
           full._buffer.count(0) == 6141)
full.blit(10, 10, 2, 2, image)
check_true('blit', full.get_pixel(11, 11) == (10, 11, 12))
check_raises('blit_wrong_length', lambda: full.blit(0, 0, 2, 2, image[:-1]))

for rotation in (0, 90):
    connection, full = panel(panels_x=2, rotation=rotation)
    w, h = full.width, full.height
    for y in range(h):
        for x in range(w):
            full.set_pixel(x, y, x, y, 1)
    full.scroll(6, -3)
    check_true('scroll_wraps_%d' % rotation,
               all(full.get_pixel((x + 6) % w, (y - 3) % h) == (x, y, 1)
                   for y in range(h) for x in range(w)))
    full.scroll(-6 - w, 3 + 2 * h)
    check_true('scroll_back_%d' % rotation, full.get_pixel(5, 7) == (5, 7, 1))

# --- pass-through to the connection ---
connection, full = panel(brightness=10, bit_depth=6, dither='ordered', min_refresh_hz=60)
check_true('settings_reach_connection',
           connection.brightness == 10 and connection.bit_depth == 6)
full.set_brightness(99)
check_true('set_brightness', connection.brightness == 99)
full.wait_frame()
full.close()
check_true('close', not connection.running)
check_raises('show_after_close', full.show, OSError)

# --- non-standard scan ---


def folded(u, v):
    return u + 64 * (v // 8 % 2), v % 8 + 8 * (v // 16)


connection, full = panel(scan=8, pixel_map=folded)
check_true('folded_geometry', connection.columns == 128 and connection.rows == 16)
full.set_pixel(1, 25, 1, 1, 1)
full.show()
check_true('folded_position', lit(connection) == [(65, 9)])
check_raises('pixel_map_missing', lambda: panel(scan=8))
check_raises('pixel_map_not_one_to_one', lambda: panel(scan=8, pixel_map=lambda u, v: (u, v % 16)))
check_raises('pixel_map_out_of_range', lambda: panel(scan=8, pixel_map=lambda u, v: (u, v)))

# --- invalid settings ---
check_raises('panels_x_zero', lambda: panel(panels_x=0))
check_raises('bad_chain_start', lambda: panel(chain_start='left'))
check_raises('bad_chain_order', lambda: panel(chain_order='zigzag'))
check_raises('bad_rotation', lambda: panel(rotation=45))
check_raises('bad_scan', lambda: panel(scan=0))
check_raises('bad_height', lambda: panel(height=48))
check_raises('bad_width', lambda: panel(width=0))

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(1 if failed else 0)
