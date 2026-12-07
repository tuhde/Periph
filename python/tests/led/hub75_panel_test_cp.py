"""CircuitPython smoke test for the HUB75 panel driver; no panel needed.

Pins default to the board's `board.MTX_*` names (Interstate 75, MatrixPortal);
define HUB75_PINS (a dict of HUB75Pins arguments) in _testconfig otherwise.
"""

import time

import _testconfig as cfg
import board
import displayio
from periph.connection.hub75_base import HUB75Pins
from periph.connection.hub75_circuitpython import HUB75Connection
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


def default_pins():
    names = dict(r1='MTX_R1', g1='MTX_G1', b1='MTX_B1', r2='MTX_R2', g2='MTX_G2', b2='MTX_B2',
                 a='MTX_ADDRA', b='MTX_ADDRB', c='MTX_ADDRC', d='MTX_ADDRD', clk='MTX_CLK',
                 lat='MTX_LAT', oe='MTX_OE')
    return {key: getattr(board, name) for key, name in names.items()}


displayio.release_displays()
pins = HUB75Pins(**getattr(cfg, 'HUB75_PINS', None) or default_pins())

connection = HUB75Connection(pins)
panel = HUB75PanelFull(connection, brightness=32)  # one 64x32 panel
check_true('canvas size', (panel.width, panel.height) == (64, 32))
panel.fill(0, 0, 64)
for x in range(64):
    panel.set_pixel(x, x % 32, 255, 255, 255)
panel.fill_rect(40, 2, 8, 8, 255, 0, 0)
panel.blit(2, 20, 2, 2, bytes((0, 255, 0)) * 4)
panel.scroll(1, 1)
check_true('get_pixel', panel.get_pixel(1, 1) == (255, 255, 255))
panel.show()
panel.wait_frame()
check_true('show and wait_frame', True)
# Keep refreshing long enough for a logic analyser capture.
time.sleep(2)
panel.set_brightness(255)
check_true('set_brightness', connection.brightness == 255)
try:
    panel.blit(0, 0, 2, 2, b'')
    check_true('blit wrong length', False)
except ValueError:
    check_true('blit wrong length', True)
panel.off()
panel.close()
try:
    panel.show()
    check_true('closed', False)
except OSError:
    check_true('closed', True)

minimal = HUB75PanelMinimal(HUB75Connection(pins))
minimal.fill(8, 8, 8)
minimal.off()
check_true('minimal', True)

print('===DONE: {} passed, {} failed==='.format(passed, failed))
