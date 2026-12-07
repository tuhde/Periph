"""Unit test for the HUB75 connections with fakes — no hardware.

Runs on CPython and on the MicroPython Unix port (`micropython` with
MICROPYPATH=python), where the viper conversion is compiled for real.
"""

import sys

MICROPYTHON = sys.implementation.name == 'micropython'


class FakeModule:
    pass


if MICROPYTHON:
    # The Unix port ships no abc module (boards get it from micropython-lib).
    abc = FakeModule()
    abc.ABC = object
    abc.abstractmethod = lambda function: function
    sys.modules['abc'] = abc
else:
    import builtins

    # Let the viper functions of the MicroPython connection run as plain Python.
    builtins.ptr8 = builtins.ptr16 = builtins.ptr32 = lambda buffer: buffer
    fake = FakeModule()
    fake.viper = lambda function: function
    sys.modules['micropython'] = fake

machine = FakeModule()
machine.Pin = type('Pin', (), {'OUT': 1, '__init__': lambda self, *a, **k: None})
machine.freq = lambda: 125000000
sys.modules['machine'] = machine
if not MICROPYTHON:
    sys.modules['uctypes'] = FakeModule()


def make_matrix_class():
    from array import array

    class FakeMatrix(array):
        """RGB565 framebuffer with the RGBMatrix methods the wrapper uses."""

        last = None

        def __new__(cls, **kwargs):
            pixels = kwargs['width'] * 2 * (1 << len(kwargs['addr_pins']))
            matrix = super().__new__(cls, 'H', [0] * pixels)
            matrix.kwargs = kwargs
            matrix.brightness = 1.0
            matrix.refreshes = 0
            matrix.deinited = False
            cls.last = matrix
            return matrix

        def refresh(self):
            self.refreshes += 1

        def deinit(self):
            self.deinited = True

    return FakeMatrix


class FakeDigitalInOut:
    log = []

    def __init__(self, pin):
        self.pin = pin

    def switch_to_output(self, value):
        FakeDigitalInOut.log.append((self.pin, value))

    value = property(None, lambda self, v: FakeDigitalInOut.log.append((self.pin, v)))

    def deinit(self):
        pass


rgbmatrix = FakeModule()
FakeMatrix = None if MICROPYTHON else make_matrix_class()
rgbmatrix.RGBMatrix = FakeMatrix
sys.modules['rgbmatrix'] = rgbmatrix
digitalio = FakeModule()
digitalio.DigitalInOut = FakeDigitalInOut
sys.modules['digitalio'] = digitalio

from periph.connection.hub75_base import (HUB75Pins, hub75_bias, hub75_on_time,  # noqa: E402
                                          hub75_table_value, hub75_timing)
from periph.connection.hub75_mock import HUB75ConnectionMock  # noqa: E402
from periph.connection import hub75_micropython  # noqa: E402
from periph.connection.output_pin import OutputPin  # noqa: E402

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
    else:
        check_true(label + ' (nothing raised)', False)


def timing_reference_values():
    references = ((64, 16, 10000000, 24, 101, 15, 150), (64, 16, 20000000, 48, 102, 28, 153),
                  (256, 16, 20000000, 47, 100, 31, 144), (64, 32, 10000000, 11, 106, 7, 144),
                  (256, 32, 20000000, 21, 103, 15, 128))
    for columns, scan, clock, sep_base, sep_hz, str_base, str_hz in references:
        name = '%dx%d @%d' % (columns, scan, clock)
        t = hub75_timing(False, columns, scan, 8, clock, 100, 400)
        check_true('separate ' + name,
                   t.base == sep_base and round(clock / t.frame_period) == sep_hz)
        t = hub75_timing(True, columns, scan, 8, clock, 100, 400)
        check_true('stream ' + name,
                   t.base == str_base and round(clock / t.frame_period) == str_hz)
    check_true('too slow', hub75_timing(False, 64, 16, 8, 100000, 100, 400) is None)
    check_true('too slow (stream)', hub75_timing(True, 64, 16, 8, 100000, 100, 400) is None)
    check_true('on-time rounding', (hub75_on_time(24, 255), hub75_on_time(24, 128),
                                    hub75_on_time(1, 127), hub75_on_time(1, 128)) == (24, 12, 0, 1))


def cell(depth, value, dither, gain):
    """Return {level: pixel count} of one uniform 4x4 cell."""
    conn = HUB75ConnectionMock()
    conn.start(bit_depth=depth, dither=dither, gain=gain, min_refresh_hz=50)
    conn.write_frame(bytes((value,)) * conn.frame_bytes)
    counts = {}
    for y in range(4):
        for x in range(4):
            level = conn.level(x, y, 0)
            counts[level] = counts.get(level, 0) + 1
    return counts


def conversion_vectors():
    check_true('table values', [hub75_table_value(8, 1, 2.2, v) for v in (10, 15, 64, 255)]
               == [7, 16, 390, 8160])
    check_true('table D=6', hub75_table_value(6, 1, 2.2, 128) == 443)
    check_true('table gain', (hub75_table_value(8, 0.5, 2.2, 128),
                              hub75_table_value(8, 0.5, 2.2, 255)) == (896, 4080))
    check_true('bias none', hub75_bias('none') == (16,) * 16)
    vectors = ((8, 10, 1, {0: 16}, {0: 12, 1: 4}), (8, 15, 1, {1: 16}, {0: 8, 1: 8}),
               (8, 64, 1, {12: 16}, {12: 13, 13: 3}), (8, 255, 1, {255: 16}, {255: 16}),
               (6, 128, 1, {14: 16}, {13: 2, 14: 14}), (8, 128, 0.5, {28: 16}, {28: 16}),
               (8, 255, 0.5, {128: 16}, {127: 8, 128: 8}))
    for depth, value, gain, none, ordered in vectors:
        name = 'D=%d v=%d gain=%s' % (depth, value, gain)
        check_true('none ' + name, cell(depth, value, 'none', gain) == none)
        check_true('ordered ' + name, cell(depth, value, 'ordered', gain) == ordered)


def chain_config():
    return dict(width=32, height=16, chain=3, gamma=1.0,
                panel_correction=[{'gain': (0.5, 1.0, 1.0)}, None, {'gamma': 2.0}])


def geometry_and_panels():
    conn = HUB75ConnectionMock()
    conn.start(**chain_config())
    check_true('chain geometry', (conn.columns, conn.rows) == (96, 16))
    conn.write_frame(bytes((128,)) * conn.frame_bytes)
    check_true('column 0 is chain position 2', conn.level(0, 0, 0) == 64)
    check_true('middle panel uses defaults', conn.level(40, 0, 0) == 128)
    check_true('last column is position 0', (conn.level(95, 0, 0), conn.level(95, 0, 1)) == (64, 128))

    conn = HUB75ConnectionMock()
    conn.start(width=32, height=16, scan=4)
    check_true('1/4 scan geometry', (conn.columns, conn.rows) == (64, 8))

    conn = HUB75ConnectionMock()
    conn.start()
    image = bytearray(conn.frame_bytes)
    image[(3 * 64 + 5) * 3] = 255
    image[(20 * 64 + 7) * 3 + 2] = 255
    conn.write(image)
    check_true('pixel placement', (conn.level(5, 3, 0), conn.level(7, 20, 2), conn.level(7, 4, 2))
               == (255, 255, 0))
    conn.clear()
    check_true('clear', conn.level(5, 3, 0) == 0 and len(conn.frames) == 2)


def driver_init():
    conn = HUB75ConnectionMock()
    conn.start(width=32, height=16, driver_init=[(0xFFC0, 11), (0x0040, 12)])
    clocks = conn.init_clocks
    expected = []
    for word, latch in ((0xFFC0, 11), (0x0040, 12)):
        for i in range(32):
            data = 0x3F if word >> (15 - i % 16) & 1 else 0
            expected.append(data | (0x40 if i >= 32 - latch else 0))
    check_true('driver init sequence', clocks == expected)


class FakeOut(OutputPin):
    level = None

    def set(self, high):
        self.level = bool(high)


def errors_and_state():
    bad = (('zero width', dict(width=0)), ('height 48', dict(height=48)), ('scan 3', dict(scan=3)),
           ('scan 32 on 32 rows', dict(scan=32)), ('bit depth 11', dict(bit_depth=11)),
           ('gamma 0', dict(gamma=0)), ('gain 1.5', dict(gain=1.5)), ('dither', dict(dither='x')),
           ('refresh 0', dict(min_refresh_hz=0)), ('refresh too high', dict(min_refresh_hz=60000)),
           ('correction length', dict(panel_correction=[None, None])),
           ('driver init columns', dict(width=40, driver_init=[(0xFFC0, 11)])))
    for label, config in bad:
        check_raises(label, ValueError, lambda: HUB75ConnectionMock().start(**config))
    check_raises('clock above 25 MHz', ValueError,
                 lambda: HUB75ConnectionMock(clock_hz=26000000).start())
    pins = HUB75ConnectionMock.default_pins()
    pins.d = None
    check_raises('missing D', ValueError, lambda: HUB75ConnectionMock(pins).start())
    pins = HUB75ConnectionMock.default_pins()
    pins.lat = pins.clk
    check_raises('duplicate pin', ValueError, lambda: HUB75ConnectionMock(pins).start())

    conn = HUB75ConnectionMock()
    conn.fail_start = True
    check_raises('allocation failure', MemoryError, conn.start)
    check_raises('no second try', OSError, conn.start)

    conn = HUB75ConnectionMock()
    conn.start(max_clock_hz=5000000)
    check_true('max_clock_hz limits', conn.effective_clock_hz == 5000000)

    en = FakeOut()
    conn = HUB75ConnectionMock(en_pin=en)
    check_raises('write before start', OSError, lambda: conn.write_frame(b''))
    conn.start()
    check_raises('second start', OSError, conn.start)
    frame = bytes((255,)) * conn.frame_bytes
    conn.write_frame(frame)
    check_raises('wrong frame size', ValueError, lambda: conn.write_frame(frame[:-1]))
    check_true('picture kept', len(conn.frames) == 1)
    check_raises('read', OSError, lambda: conn.read(1))
    check_raises('write_read', OSError, lambda: conn.write_read(b'\x00', 1))
    conn.disable()
    check_true('disable blanks and drops EN', conn.blanked and en.level is False)
    conn.write_frame(bytes(conn.frame_bytes))
    check_true('writes ignored while disabled', len(conn.frames) == 1)
    conn.enable()
    check_true('enable resumes', not conn.blanked and en.level is True and conn.level(0, 0, 0) == 255)
    conn.set_brightness(40)
    check_true('brightness', conn.brightness == 40)
    conn.close()
    check_true('close', not conn.running)
    check_raises('write after close', OSError, lambda: conn.write_frame(frame))


def micropython_viper_matches_reference():
    from array import array
    conn = HUB75ConnectionMock()
    conn.start(dither='ordered', gain=(1.0, 0.7, 0.4), chain=2,
               panel_correction=[{'gamma': 1.6}, None])
    rgb = bytearray((i * 7 + i // 5) % 256 for i in range(conn.frame_bytes))
    conn.write_frame(rgb)
    info = array('i', (conn.columns, conn.scan, conn.bit_depth))
    info.extend(conn._bias)
    info.extend(conn._column_table)
    planes = bytearray(len(conn.planes))
    hub75_micropython._pack_viper(planes, rgb, conn._tables, info)
    check_true('viper conversion equals the reference', planes == conn.planes)
    hub75_micropython._zero_viper(planes, len(planes))
    check_true('viper clear', planes == bytearray(len(planes)))


def circuitpython_wrapper():
    from periph.connection.hub75_circuitpython import HUB75Connection
    pins = HUB75Pins(r1='r1', g1='g1', b1='b1', r2='r2', g2='g2', b2='b2', a='a', b='b', c='c',
                     d='d', clk='clk', lat='lat', oe='oe')
    conn = HUB75Connection(pins)
    check_true('OE high at construction', FakeDigitalInOut.log == [('oe', True)])
    conn.start(gamma=1.0)
    matrix = FakeMatrix.last
    kw = matrix.kwargs
    check_true('RGBMatrix arguments', kw['width'] == 64 and kw['tile'] == 1 and not kw['serpentine']
               and kw['bit_depth'] == 6 and len(kw['addr_pins']) == 4)
    frame = bytearray(conn.frame_bytes)
    frame[0:6] = bytes((255, 0, 0, 0, 255, 0))
    frame[6:9] = bytes((0, 0, 255))
    conn.write_frame(frame)
    check_true('RGB565 primaries', matrix.tolist()[:3] == [0xF800, 0x07E0, 0x001F])
    conn.set_brightness(128)
    check_true('brightness applied in conversion', matrix[0] == 16 << 11)
    conn.wait_frame()
    conn.disable()
    check_true('disable', matrix.brightness == 0.0)
    conn.enable()
    check_true('enable', matrix.brightness == 1.0)
    conn.close()
    check_true('deinit', matrix.deinited)


timing_reference_values()
conversion_vectors()
geometry_and_panels()
driver_init()
errors_and_state()
micropython_viper_matches_reference()
if not MICROPYTHON:
    circuitpython_wrapper()

print('===DONE: {} passed, {} failed==='.format(passed, failed))
sys.exit(1 if failed else 0)
