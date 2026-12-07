"""MicroPython (RP2) smoke test for the HUB75 panel driver; no panel needed."""

import time

from periph.connection.hub75_base import HUB75Pins
from periph.connection.hub75_micropython import HUB75Connection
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


# R1..B2 on GP0-5, A-D on GP6-9, CLK GP11, LAT GP12, OE GP13.
pins = HUB75Pins(r1=0, g1=1, b1=2, r2=3, g2=4, b2=5, a=6, b=7, c=8, d=9, clk=11, lat=12, oe=13)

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
