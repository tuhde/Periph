# ST7735 demo — test card and motion on a 1.8" 128 x 160 panel (MicroPython, Raspberry Pi Pico).
# Colour bars, ramps and a one-pixel frame with both diagonals show whether colours and
# the panel preset is right; then partial redraw, hardware scrolling and all four rotations.
# Wiring: SDA=GP19 (SPI0 MOSI), SCL=GP18 (SPI0 SCK), CS=GP17, DC=GP20, RES=GP21, BL=GP22.
import time
from array import array
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.st7735 import ST7735Full

PANEL = ST7735Full.GREEN_128X160                                     # other presets work unchanged

spi = SPI(0, baudrate=15_000_000, polarity=0, phase=0)              # Create SPI bus, (id=0, baud=15 MHz, mode=0)
connection = DisplayConnection(spi, MicroPythonOutputPin(17), MicroPythonOutputPin(20),
                               MicroPythonOutputPin(21), None,
                               bl=MicroPythonOutputPin(22))          # Create display connection, (spi, cs, dc, res, busy=None, bl=None)
tft = ST7735Full(connection, PANEL)                                  # Create ST7735 driver, (connection, panel=GREEN_128X160)

start = time.ticks_ms()
tft.fill(tft.BLACK)                                                  # Fill screen, (color) → None
print('full-screen fill: %d ms' % time.ticks_diff(time.ticks_ms(), start))

# Eight vertical colour bars in the top half
bars = (tft.WHITE, tft.YELLOW, tft.CYAN, tft.GREEN, tft.MAGENTA, tft.RED, tft.BLUE, tft.BLACK)
bar = tft.width // 8
for i, color in enumerate(bars):
    tft.fill_rect(i * bar, 0, bar, tft.height // 2, color)           # Fill rectangle, (x, y, w, h, color) → None

# Red, green, blue and gray ramps in the bottom half, streamed from a one-row buffer
ramp_height = tft.height // 8
row = array('H', [0] * tft.width)
for band, mask in enumerate(((1, 0, 0), (0, 1, 0), (0, 0, 1), (1, 1, 1))):
    for x in range(tft.width):
        level = x * 255 // (tft.width - 1)
        row[x] = tft.color565(level * mask[0], level * mask[1], level * mask[2])
    tft.begin_pixels(0, tft.height // 2 + band * ramp_height, tft.width, ramp_height)  # Open memory write, (x, y, w, h) → None
    for _ in range(ramp_height):
        tft.write_pixels(row)                                        # Append pixels, (data) → None
    tft.end_pixels()                                                 # Close memory write, () → None


def frame():
    """White one-pixel frame and both diagonals; a shifted picture means wrong offsets."""
    tft.draw_rect(0, 0, tft.width, tft.height, tft.WHITE)            # Rectangle outline, (x, y, w, h, color) → None
    tft.draw_line(0, 0, tft.width - 1, tft.height - 1, tft.WHITE)    # Line, (x0, y0, x1, y1, color) → None
    tft.draw_line(0, tft.height - 1, tft.width - 1, 0, tft.WHITE)    # Line, (x0, y0, x1, y1, color) → None


frame()
time.sleep(2)

# Bouncing 24 x 24 square: only its old position is erased
x, y, dx, dy, size = 1, 1, 3, 2, 24
for _ in range(200):
    old_x, old_y = x, y
    if not 0 <= x + dx <= tft.width - size:
        dx = -dx
    if not 0 <= y + dy <= tft.height - size:
        dy = -dy
    x, y = x + dx, y + dy
    tft.fill_rect(old_x, old_y, size, size, tft.BLACK)               # Fill rectangle, (x, y, w, h, color) → None
    tft.fill_rect(x, y, size, size, tft.YELLOW)                      # Fill rectangle, (x, y, w, h, color) → None
    time.sleep_ms(10)

# Scroll the whole picture once around in hardware
tft.set_scroll_area(0, 0)                                            # Scroll areas, (top=0, bottom=0) → None
for offset in range(tft.height + 1):
    tft.scroll(offset)                                               # Scroll, (offset) → None
    time.sleep_ms(8)
tft.scroll_off()                                                     # Leave scroll mode, () → None

# All four orientations, each with the frame and a corner mark at the logical origin
for rotation in range(4):
    tft.set_rotation(rotation)                                       # Orientation, (rotation 0..3) → None
    tft.fill(tft.BLACK)                                              # Fill screen, (color) → None
    frame()
    tft.fill_rect(4, 4, 24, 12, tft.RED)                             # Fill rectangle, (x, y, w, h, color) → None
    time.sleep(1.5)

tft.sleep()                                                          # Sleep, () → None
