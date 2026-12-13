# ST7789 minimal example: a 240x320 IPS TFT module on a Raspberry Pi Pico (MicroPython).
# Wiring: SDA=GP19 (SPI0 MOSI), SCL=GP18 (SPI0 SCK), CS=GP17, DC=GP20, RES=GP21, BL=GP22.
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.st7789 import ST7789Minimal

spi = SPI(0, baudrate=32_000_000, polarity=0, phase=0)              # Create SPI bus, (id=0, baud=32 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
bl = MicroPythonOutputPin(22)                                        # Create backlight pin, (pin=22) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None, bl=bl)        # Create display connection, (spi, cs, dc, res, busy=None, bl=None)

tft = ST7789Minimal(connection)                                      # Create ST7789 driver, (connection, width=240, height=320, x_offset=None, y_offset=None, rotation=0, invert=True, bgr=False)

tft.fill(tft.BLUE)                                                   # Fill screen, (color) → None
tft.fill_rect(20, 20, 100, 60, tft.RED)                              # Fill rectangle, (x, y, w, h, color) → None
tft.draw_pixel(120, 160, tft.WHITE)                                  # Set one pixel, (x, y, color) → None

n = 0
while True:
    color = tft.color565(n % 256, 255 - n % 256, 128)                # Pack RGB888, (r, g, b) → int RGB565
    tft.fill_rect(20, 100, 200, 40, color)                           # Fill rectangle, (x, y, w, h, color) → None
    n += 8
