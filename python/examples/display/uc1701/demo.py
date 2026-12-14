# UC1701 demo: a bouncing ball with a contrast sweep on a 102 x 64 LCD (EA DOGS102), Raspberry Pi Pico (MicroPython).
# Wiring: SDA=GP19 (SPI0 MOSI), SCK=GP18 (SPI0 SCK), CS0=GP17, CD=GP20, RST=GP21; VDD2/3 = 3V3.
import time
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.uc1701 import UC1701Full

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)                # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create CD (A0) pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RST pin, (pin=21) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None)               # Create display connection, (spi, cs, dc, res, busy=None)

lcd = UC1701Full(connection)                                         # Create UC1701 driver, (connection, width=102, height=64, column_offset=30, bias=9,
                                                                     # resistor_ratio=7, contrast=16, seg_reverse=True, com_reverse=False)

# --- Bounce a ball inside a border for 10 s at about 10 frames per second ---
# LCDs respond slowly, so a higher frame rate would only smear the ball.
lcd.clear()                                                          # Clear framebuffer, ()
lcd.draw_rect(0, 0, 102, 64)                                         # Draw rectangle, (x, y, w, h, on=True, fill=False)
bx, by, dx, dy = 20, 12, 3, 2
for frame in range(100):
    lcd.draw_rect(bx, by, 6, 6, False, True)                         # Draw rectangle, (x, y, w, h, on=True, fill=False)
    if not 1 <= bx + dx <= 95:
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
# At the default ratio 7 the UC1701 accepts at most 37 (VLCD limit).
start = 16
for offset in list(range(0, -17, -1)) + list(range(-15, 17)) + list(range(15, -1, -1)):
    lcd.set_contrast(max(0, min(37, start + offset)))                # Set electronic volume, (value 0..63)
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
