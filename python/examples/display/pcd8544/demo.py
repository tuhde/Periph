# PCD8544 demo example: a bouncing ball with a contrast sweep on a Nokia 5110 LCD, Raspberry Pi Pico (MicroPython).
# Wiring: DIN=GP19 (SPI0 MOSI), CLK=GP18 (SPI0 SCK), CE=GP17, DC=GP20, RST=GP21; VCC = 3V3.
import time
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.pcd8544 import PCD8544Full

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)                # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create SCE (CE) pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES pin, (pin=21) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None)               # Create display connection, (spi, cs, dc, res, busy=None)

lcd = PCD8544Full(connection)                                        # Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7,
                                                                     # temp_coefficient=0 0..3); blank screen → raise contrast, black → lower it

# --- Bounce a ball inside a border for 10 s at about 5 frames per second ---
# This LCD responds slowly, so a higher frame rate would only smear the ball.
lcd.clear()                                                          # Clear framebuffer, ()
lcd.draw_rect(0, 0, 84, 48)                                          # Draw rectangle, (x, y, w, h, on=True, fill=False)
bx, by, dx, dy = 10, 8, 3, 2
for frame in range(50):
    lcd.draw_rect(bx, by, 4, 4, False, True)                         # Draw rectangle, (x, y, w, h, on=True, fill=False)
    if not 1 <= bx + dx <= 79:
        dx = -dx
    if not 1 <= by + dy <= 43:
        dy = -dy
    bx += dx
    by += dy
    lcd.draw_rect(bx, by, 4, 4, True, True)                          # Draw rectangle, (x, y, w, h, on=True, fill=False)
    lcd.show()                                                       # Send framebuffer to the display, ()
    time.sleep(0.2)

# --- Sweep the contrast 10 steps below to 10 steps above the start value and back ---
# Shows how far the usable LCD voltage range of this panel reaches.
start = 60
for offset in list(range(-10, 11)) + list(range(9, -11, -1)) + [0]:
    lcd.set_contrast(max(0, min(90, start + offset)))                # Set LCD voltage VOP, (value 0..90)
    time.sleep(0.15)

# --- Invert twice, then power down with a blank RAM ---
for i in range(2):
    lcd.set_invert(True)                                             # Invert display, (on)
    time.sleep(0.4)
    lcd.set_invert(False)                                            # Invert display, (on)
    time.sleep(0.4)
lcd.sleep()                                                          # Enter power-down, ()
