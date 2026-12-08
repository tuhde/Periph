# SSD1680 minimal example: Waveshare 2.7inch e-Paper (B) V2 on a Raspberry Pi Pico (MicroPython).
# Wiring: DIN=GP19 (SPI0 MOSI), CLK=GP18 (SPI0 SCK), CS=GP17, DC=GP20, RST=GP21, BUSY=GP22.
from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.ssd1680 import SSD1680Minimal

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)               # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
busy = MicroPythonPin(Pin(22, Pin.IN))                               # Create BUSY pin, (pin=22) → InputPin
connection = DisplayConnection(spi, cs, dc, res, busy,
                               reset_pulse_us=10000)                 # Create display connection, (spi, cs, dc, res, busy, reset_pulse_us=200 µs)

epd = SSD1680Minimal(connection, height=264)                         # Create SSD1680 driver, (connection, width=176, height=296, busy_timeout_ms=30000 ms)
epd.clear(SSD1680Minimal.WHITE)                                      # Fill framebuffer, (color=WHITE)
epd.set_pixel(10, 10, SSD1680Minimal.BLACK)                          # Set one pixel, (x, y, color=BLACK)
for x in range(20, 120):
    epd.set_pixel(x, 40, SSD1680Minimal.RED)                         # Set one pixel, (x, y, color=BLACK)
epd.show()                                                           # Refresh panel (blocks for several seconds), () → None
epd.sleep()                                                          # Enter deep sleep, () → None
