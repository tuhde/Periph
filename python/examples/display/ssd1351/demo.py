# SSD1351 demo example: a colour test card on a Waveshare 1.5inch RGB OLED (MicroPython, Raspberry Pi Pico).
# Wiring: DIN=GP19 (SPI0 MOSI), CLK=GP18 (SPI0 SCK), CS=GP17, DC=GP20, RST=GP21 (no BUSY line).
import time
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.ssd1351 import SSD1351Full

spi = SPI(0, baudrate=8_000_000, polarity=0, phase=0)               # Create SPI bus, (id=0, baud=8 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None)               # Create display connection, (spi, cs, dc, res, busy=None)
oled = SSD1351Full(connection)                                       # Create SSD1351 driver, (connection, width=128, height=128, remap=0x44)

# --- Draw the test card into the framebuffer ---
# Eight 16-pixel colour bars in the top half, a 128-step gray ramp and a 64-step red/green/blue
# ramp in the bottom half show that all channels and the 5-6-5 depth work; the one-pixel frame
# shows that the whole 128 x 128 area is addressed.
bars = (oled.WHITE, oled.YELLOW, oled.CYAN, oled.GREEN, oled.MAGENTA, oled.RED, oled.BLUE, oled.BLACK)
oled.clear(oled.BLACK)                                               # Fill framebuffer, (color=BLACK)
for x in range(128):
    oled.draw_rect(x, 1, 1, 62, bars[x // 16], True)                 # Filled rectangle, (x, y, w, h, color=WHITE, fill=False)
    g = x * 255 // 127
    oled.draw_rect(x, 66, 1, 20, oled.rgb(g, g, g), True)            # Filled rectangle, (x, y, w, h, color=WHITE, fill=False)
for x in range(64):
    v = x * 255 // 63
    oled.draw_rect(2 * x, 88, 2, 12, oled.rgb(v, 0, 0), True)       # Filled rectangle, (x, y, w, h, color=WHITE, fill=False)
    oled.draw_rect(2 * x, 100, 2, 12, oled.rgb(0, v, 0), True)      # Filled rectangle, (x, y, w, h, color=WHITE, fill=False)
    oled.draw_rect(2 * x, 112, 2, 14, oled.rgb(0, 0, v), True)      # Filled rectangle, (x, y, w, h, color=WHITE, fill=False)
oled.draw_rect(0, 0, 128, 128, oled.WHITE)                           # Rectangle outline, (x, y, w, h, color=WHITE, fill=False)
oled.draw_line(0, 0, 127, 127, oled.WHITE)                           # Software line, (x0, y0, x1, y1, color=WHITE)

# --- Send it once and time the transfer ---
t0 = time.ticks_ms()
oled.show()                                                          # Send framebuffer, () → None
print('show() took', time.ticks_diff(time.ticks_ms(), t0), 'ms')
time.sleep(2)

# --- Fade the master contrast down and back up ---
for n in list(range(16, 0, -1)) + list(range(1, 17)):
    oled.set_master_contrast(n)                                      # Master contrast, (n 1..16) n/16
    time.sleep_ms(80)

# --- Flash the inverse mode twice ---
for _ in range(2):
    oled.set_display_mode(oled.MODE_INVERSE)                         # Display mode, (mode)
    time.sleep_ms(400)
    oled.set_display_mode(oled.MODE_NORMAL)                          # Display mode, (mode)
    time.sleep_ms(400)

# --- Scroll the test card ---
# The chip scrolls its own RAM; stopping it rewrites the RAM from the framebuffer.
oled.scroll_horizontal(True, 1, 0, 128, 1)                           # Scroll setup, (right, columns, start_row, rows, interval 1..3)
oled.scroll_start()                                                  # Start scrolling, ()
time.sleep(5)
oled.scroll_stop()                                                   # Stop scrolling and redraw RAM, ()
time.sleep(1)

# --- Power down ---
oled.sleep()                                                         # Sleep, (deep=False)
