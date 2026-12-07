# Every operation of HUB75PanelFull on one 64x32 panel.
import time

from periph.connection.hub75_base import HUB75Pins
from periph.connection.hub75_micropython import HUB75Connection
from periph.chips.led.hub75_panel import HUB75PanelFull

pins = HUB75Pins(r1=0, g1=1, b1=2, r2=3, g2=4, b2=5, a=6, b=7, c=8, d=9, e=10,
                 clk=11, lat=12, oe=13)                    # Describe the wiring, (r1..b2, a, b, c, d, e, clk, lat, oe as GPIO numbers)
connection = HUB75Connection(pins)                         # Create HUB75 connection, (pins, clock_hz=10000000 Hz, en_pin=None)
panel = HUB75PanelFull(connection, width=64, height=32,    # Create panel driver, (connection, width=64 px, height=32 px,
                       panels_x=1, panels_y=1,             #  panels_x=1, panels_y=1,
                       chain_start='top_right',            #  chain_start='top_right',
                       chain_order='progressive',          #  chain_order='progressive',
                       rotation=0, scan=None,              #  rotation=0 °, scan=None, pixel_map=None,
                       invert_clk=False, blanking_ns=400,  #  driver_init=None, invert_clk=False, blanking_ns=400 ns,
                       max_clock_hz=25000000,              #  max_clock_hz=25000000 Hz,
                       gamma=2.2, gain=(1.0, 0.9, 0.8),    #  gamma=2.2, gain=1.0, panel_correction=None,
                       bit_depth=8, dither='ordered',      #  bit_depth=8, dither='none',
                       brightness=128, min_refresh_hz=100) #  brightness=255, min_refresh_hz=100 Hz)
                                                           # configures the panel and starts the refresh

w = panel.width                                            # Read canvas width, → int px
                                                           # width of the whole grid after rotation
h = panel.height                                           # Read canvas height, → int px
                                                           # height of the whole grid after rotation
print('canvas', w, 'x', h)

panel.fill(0, 0, 40)                                       # Fill and show, (r, g, b) → None
                                                           # the only drawing call that shows at once
time.sleep(1)
panel.set_pixel(0, 0, 255, 255, 255)                       # Set one pixel, (x px, y px, r, g, b) → None
                                                           # changes only the buffer
print(panel.get_pixel(0, 0))                               # Read one pixel, (x px, y px) → (r, g, b)
                                                           # returns what the buffer holds
panel.fill_rect(8, 8, 16, 8, 255, 0, 0)                    # Fill a rectangle, (x, y, w, h px, r, g, b) → None
                                                           # clipped to the canvas
image = bytes((0, 255, 0)) * 64
panel.blit(32, 8, 8, 8, image)                             # Copy an image, (x, y, w, h px, data RGB888) → None
                                                           # data holds w * h * 3 bytes, row by row
panel.show()                                               # Show the buffer, () → None
                                                           # the connection swaps without tearing
panel.wait_frame()                                         # Wait for the swap, () → None
                                                           # returns when the new frame is on the panel
time.sleep(1)

for _ in range(w):
    panel.scroll(1, 0)                                     # Shift the picture, (dx px, dy px) → None
                                                           # wraps around the edges
    panel.show()                                           # Show the buffer, () → None
    panel.wait_frame()                                     # Wait for the swap, () → None

panel.set_brightness(32)                                   # Dim the panel, (level 0–255) → None
                                                           # acts without show()
time.sleep(1)
panel.off()                                                # Show black, () → None
                                                           # fills the whole canvas
panel.close()                                              # Release the connection, () → None
                                                           # stops the refresh and darkens the panel
