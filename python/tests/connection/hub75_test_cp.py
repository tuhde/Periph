"""CircuitPython smoke test for HUB75Connection; no panel needed.

Pins default to the board's `board.MTX_*` names (Interstate 75, MatrixPortal);
define HUB75_PINS (a dict of HUB75Pins arguments) in _testconfig otherwise.
"""

import _testconfig as cfg
import board
import displayio
from periph.connection.hub75_base import HUB75Pins
from periph.connection.hub75_circuitpython import HUB75Connection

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


def default_pins():
    names = dict(r1='MTX_R1', g1='MTX_G1', b1='MTX_B1', r2='MTX_R2', g2='MTX_G2', b2='MTX_B2',
                 a='MTX_ADDRA', b='MTX_ADDRB', c='MTX_ADDRC', d='MTX_ADDRD', clk='MTX_CLK',
                 lat='MTX_LAT', oe='MTX_OE')
    return {key: getattr(board, name) for key, name in names.items()}


displayio.release_displays()
pins = HUB75Pins(**getattr(cfg, 'HUB75_PINS', None) or default_pins())

connection = HUB75Connection(pins)
connection.start()  # one 64x32 panel
frame = bytearray(i % 256 for i in range(connection.frame_bytes))
connection.write_frame(frame)
connection.wait_frame()
check_true('write_frame', True)
connection.set_brightness(32)
connection.clear()
connection.disable()
connection.enable()
check_true('brightness, clear, disable, enable', True)

try:
    connection.write_frame(frame[:-1])
    check_true('wrong size raises', False)
except ValueError:
    check_true('wrong size raises', True)

try:
    connection.read(1)
    check_true('read raises', False)
except OSError:
    check_true('read raises', True)

connection.close()
again = HUB75Connection(pins)
again.start()
again.close()
check_true('restart after close', True)

print('===DONE: {} passed, {} failed==='.format(passed, failed))
