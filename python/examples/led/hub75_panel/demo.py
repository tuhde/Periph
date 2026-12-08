# Bring up a single panel or a chain: orientation, dark gradient, animation.
import time

from periph.connection.hub75_base import HUB75Pins
from periph.connection.hub75_micropython import HUB75Connection
from periph.chips.led.hub75_panel import HUB75PanelFull

# Size of one panel and the arrangement of the grid, as seen from the front.
WIDTH = 64
HEIGHT = 32
PANELS_X = 1
PANELS_Y = 1
CHAIN_START = 'top_right'
CHAIN_ORDER = 'progressive'
ROTATION = 0

pins = HUB75Pins(r1=0, g1=1, b1=2, r2=3, g2=4, b2=5, a=6, b=7, c=8, d=9, e=10,
                 clk=11, lat=12, oe=13)                    # Describe the wiring, (r1..b2, a, b, c, d, e, clk, lat, oe as GPIO numbers)


def open_panel(dither):
    connection = HUB75Connection(pins)                     # Create HUB75 connection, (pins, clock_hz=10000000 Hz, en_pin=None)
    return HUB75PanelFull(connection, WIDTH, HEIGHT,       # Create panel driver, (connection, width px, height px,
                          panels_x=PANELS_X,               #  panels_x=1, panels_y=1,
                          panels_y=PANELS_Y,
                          chain_start=CHAIN_START,         #  chain_start='top_right', chain_order='progressive',
                          chain_order=CHAIN_ORDER,
                          rotation=ROTATION,               #  rotation=0 °, dither='none', brightness=255)
                          dither=dither, brightness=128)


def chain_position(x, y):
    """Chain position of the panel that shows canvas pixel (x, y)."""
    grid_width, grid_height = PANELS_X * WIDTH, PANELS_Y * HEIGHT
    if ROTATION == 90:
        x, y = grid_width - 1 - y, x
    elif ROTATION == 180:
        x, y = grid_width - 1 - x, grid_height - 1 - y
    elif ROTATION == 270:
        x, y = y, grid_height - 1 - x
    column, row = x // WIDTH, y // HEIGHT
    if CHAIN_START.startswith('bottom'):
        row = PANELS_Y - 1 - row
    from_right = CHAIN_START.endswith('right')
    if CHAIN_ORDER == 'serpentine' and row % 2:
        from_right = not from_right
    return row * PANELS_X + (PANELS_X - 1 - column if from_right else column)


panel = open_panel('none')

# --- Orientation check ---
# Every panel gets a red marker in its top left corner and one white square per
# chain position plus one. A marker elsewhere or a wrong count shows a wrong
# arrangement or a panel mounted the wrong way round.
cell_width, cell_height = (HEIGHT, WIDTH) if ROTATION in (90, 270) else (WIDTH, HEIGHT)
for top in range(0, panel.height, cell_height):            # Read canvas height, → int px
    for left in range(0, panel.width, cell_width):         # Read canvas width, → int px
        panel.fill_rect(left, top, 4, 4, 255, 0, 0)        # Fill a rectangle, (x, y, w, h px, r, g, b) → None
        per_line = cell_width // 4
        for i in range(chain_position(left, top) + 1):
            panel.fill_rect(left + 4 * (i % per_line),     # Fill a rectangle, (x, y, w, h px, r, g, b) → None
                            top + 6 + 4 * (i // per_line), 2, 2, 255, 255, 255)
panel.show()                                               # Show the buffer, () → None
time.sleep(5)

# --- Dark gradient, without and with dithering ---
# The lowest quarter of the input range is where gamma 2.2 rounds many values to
# black. Dithering is fixed at start, so the second run needs a new connection.
for dither in ('none', 'ordered'):
    panel.close()                                          # Release the connection, () → None
    panel = open_panel(dither)
    for x in range(panel.width):                           # Read canvas width, → int px
        value = x * 63 // (panel.width - 1)                # Read canvas width, → int px
        panel.fill_rect(x, 0, 1, panel.height, value, value, value)  # Fill a rectangle, (x, y, w, h px, r, g, b) → None
    panel.show()                                           # Show the buffer, () → None
    print('dither:', dither)
    time.sleep(5)

# --- Bouncing square ---
# The square crosses every panel border; wait_frame() paces the animation to the
# panel refresh, so no frame is skipped.
panel.fill(0, 0, 0)                                        # Fill and show, (r, g, b) → None
x, y, dx, dy, size = 0, 0, 1, 1, 8
for _ in range(1000):
    panel.fill_rect(x, y, size, size, 0, 0, 0)             # Fill a rectangle, (x, y, w, h px, r, g, b) → None
    if not 0 <= x + dx <= panel.width - size:              # Read canvas width, → int px
        dx = -dx
    if not 0 <= y + dy <= panel.height - size:             # Read canvas height, → int px
        dy = -dy
    x += dx
    y += dy
    panel.fill_rect(x, y, size, size, 0, 160, 255)         # Fill a rectangle, (x, y, w, h px, r, g, b) → None
    panel.show()                                           # Show the buffer, () → None
    panel.wait_frame()                                     # Wait for the swap, () → None

panel.off()                                                # Show black, () → None
panel.close()                                              # Release the connection, () → None
