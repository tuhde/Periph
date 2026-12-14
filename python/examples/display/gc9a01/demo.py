# GC9A01 demo — analogue gauge on a round 240 x 240 panel (MicroPython, Raspberry Pi Pico).
# Three colour bands, tick marks every 6 degrees and a needle that sweeps over 270 degrees,
# erasing only its old line. The L mark belongs left of the top centre (on the right means a
# wrong mirror_x). The face is redrawn in all four rotations.
# Wiring: SDA=GP19 (SPI0 MOSI), SCL=GP18 (SPI0 SCK), CS=GP17, DC=GP20, RES=GP21, BL=GP22.
import time
from array import array
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.gc9a01 import GC9A01Full

spi = SPI(0, baudrate=10_000_000, polarity=0, phase=0)              # Create SPI bus, (id=0, baud=10 MHz, mode=0)
connection = DisplayConnection(spi, MicroPythonOutputPin(17), MicroPythonOutputPin(20),
                               MicroPythonOutputPin(21), None,
                               bl=MicroPythonOutputPin(22))          # Create display connection, (spi, cs, dc, res, busy=None, bl=None)
tft = GC9A01Full(connection)                                        # Create GC9A01 driver, (connection, rotation=0, mirror_x=True, invert=True, bgr=True)

# sin(0), sin(3), ... sin(90 degrees), scaled by 1000
_SIN = (0, 52, 105, 156, 208, 259, 309, 358, 407, 454, 500, 545, 588, 629, 669, 707,
        743, 777, 809, 839, 866, 891, 914, 934, 951, 966, 978, 988, 995, 999, 1000)


def sin1000(deg):
    """1000 * sin(deg) for multiples of 3 degrees."""
    deg %= 360
    sign = 1
    if deg >= 180:
        deg, sign = deg - 180, -1
    if deg > 90:
        deg = 180 - deg
    return sign * _SIN[deg // 3]


def point(deg, radius):
    """Screen position `radius` pixels from the centre, clockwise from 12 o'clock."""
    return (120 + radius * sin1000(deg) // 1000, 120 - radius * sin1000(deg + 90) // 1000)


def disc(radius, color):
    """Filled circle around the centre, one rectangle per row."""
    x = radius
    for dy in range(radius + 1):
        while x * x + dy * dy > radius * radius:
            x -= 1
        tft.fill_rect(120 - x, 120 - dy, 2 * x + 1, 1, color)        # Fill rectangle, (x, y, w, h, color) → None
        tft.fill_rect(120 - x, 120 + dy, 2 * x + 1, 1, color)        # Fill rectangle, (x, y, w, h, color) → None


def face():
    """Colour bands, ticks and the L mark."""
    disc(119, tft.RED)
    disc(112, tft.YELLOW)
    disc(105, tft.GREEN)
    disc(98, tft.BLACK)
    for deg in range(0, 360, 6):
        x0, y0 = point(deg, 82 if deg % 30 == 0 else 90)
        x1, y1 = point(deg, 96)
        tft.draw_line(x0, y0, x1, y1, tft.WHITE)                     # Line, (x0, y0, x1, y1, color) → None
    tft.fill_rect(92, 44, 4, 20, tft.CYAN)                           # Fill rectangle, (x, y, w, h, color) → None
    tft.fill_rect(92, 60, 12, 4, tft.CYAN)                           # Fill rectangle, (x, y, w, h, color) → None


start = time.ticks_ms()
tft.fill(tft.BLACK)                                                  # Fill screen, (color) → None
print('full-screen fill: %d ms' % time.ticks_diff(time.ticks_ms(), start))

for rotation in range(4):
    tft.set_rotation(rotation)                                       # Orientation, (rotation 0..3) → None
    face()
    old = None
    # 0 % is at -135 degrees from 12 o'clock, 100 % at +135 degrees
    for step in list(range(91)) + list(range(89, -1, -1)):
        x, y = point(225 + 3 * step, 54)
        if old:
            tft.draw_line(120, 120, old[0], old[1], tft.BLACK)       # Line, (x0, y0, x1, y1, color) → None
        tft.draw_line(120, 120, x, y, tft.WHITE)                     # Line, (x0, y0, x1, y1, color) → None
        old = (x, y)
        disc(6, tft.RED)
        time.sleep_ms(10)
    time.sleep(1)

tft.sleep()                                                          # Sleep, () → None
