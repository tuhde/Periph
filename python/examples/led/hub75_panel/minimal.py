# One 64x32 panel on an RP2040 / RP2350 board.
import time

from periph.connection.hub75_base import HUB75Pins
from periph.connection.hub75_micropython import HUB75Connection
from periph.chips.led.hub75_panel import HUB75PanelMinimal

pins = HUB75Pins(r1=0, g1=1, b1=2, r2=3, g2=4, b2=5, a=6, b=7, c=8, d=9, e=10,
                 clk=11, lat=12, oe=13)                    # Describe the wiring, (r1..b2, a, b, c, d, e, clk, lat, oe as GPIO numbers)
connection = HUB75Connection(pins)                         # Create HUB75 connection, (pins, clock_hz=10000000 Hz, en_pin=None)
panel = HUB75PanelMinimal(connection)                      # Create panel driver, (connection, width=64 px, height=32 px)

while True:
    panel.fill(255, 0, 0)                                  # Fill the panel red, (r=0–255, g=0–255, b=0–255) → None
    time.sleep(1)
    panel.fill(0, 255, 0)                                  # Fill the panel green, (r=0–255, g=0–255, b=0–255) → None
    time.sleep(1)
    panel.fill(0, 0, 255)                                  # Fill the panel blue, (r=0–255, g=0–255, b=0–255) → None
    time.sleep(1)
    panel.off()                                            # Show black, () → None
    time.sleep(1)
