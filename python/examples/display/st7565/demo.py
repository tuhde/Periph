# ST7565 demo example: a bouncing ball with a contrast sweep on a 128 x 64 LCD, Raspberry Pi Pico (MicroPython).
# Wiring: SI=GP19 (SPI0 MOSI), SCL=GP18 (SPI0 SCK), CS1B=GP17, A0=GP20, RSTB=GP21; VDD = 3V3.
import time
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.st7565 import ST7565Full

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)                # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS1B pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create A0 (D/C) pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RSTB pin, (pin=21) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None)               # Create display connection, (spi, cs, dc, res, busy=None)

lcd = ST7565Full(connection)                                         # Create ST7565 driver, (connection, width=128, height=64, column_offset=4, bias=9,
                                                                     # regulation_ratio=6.5, contrast=22, booster=4, seg_reverse=False, com_reverse=True)

# --- Bounce a ball inside a border for 10 s at about 10 frames per second ---
# LCDs respond slowly, so a higher frame rate would only smear the ball.
lcd.clear()                                                          # Clear framebuffer, ()
lcd.draw_rect(0, 0, 128, 64)                                         # Draw rectangle, (x, y, w, h, on=True, fill=False)
bx, by, dx, dy = 20, 12, 3, 2
for frame in range(100):
    lcd.draw_rect(bx, by, 6, 6, False, True)                         # Draw rectangle, (x, y, w, h, on=True, fill=False)
    if not 1 <= bx + dx <= 121:
        dx = -dx
    if not 1 <= by + dy <= 57:
        dy = -dy
    bx += dx
    by += dy
    lcd.draw_rect(bx, by, 6, 6, True, True)                          # Draw rectangle, (x, y, w, h, on=True, fill=False)
    lcd.show()                                                       # Send framebuffer to the display, ()
    time.sleep(0.1)

# --- Sweep the contrast around its start value ---
# 16 steps down and up again shows how far the usable range of this panel reaches.
start = 22
for offset in list(range(0, -17, -1)) + list(range(-15, 17)) + list(range(15, -1, -1)):
    lcd.set_contrast(max(0, min(63, start + offset)))                # Set electronic volume, (value 0..63)
    time.sleep(0.08)

# --- Invert twice, rotate by 180° and back ---
for i in range(2):
    lcd.set_invert(True)                                             # Invert display, (on)
    time.sleep(0.4)
    lcd.set_invert(False)                                            # Invert display, (on)
    time.sleep(0.4)
lcd.set_flip(True, True)                                             # Mirror display, (horizontal, vertical)
time.sleep(1.5)
lcd.set_flip(False, False)                                           # Mirror display, (horizontal, vertical)
time.sleep(1.5)

# --- Hardware scroll, then power save ---
# The start line moves the picture inside the controller, no data is sent again.
for line in list(range(64)) + list(range(63, -1, -1)):
    lcd.set_start_line(line)                                         # Scroll the image up, (line 0..63)
    time.sleep(0.03)
lcd.sleep()                                                          # Enter power save, ()
