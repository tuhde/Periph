# SSD1675A minimal example: SSD1675A / IL3897 e-paper panel (160 x 296) on a Raspberry Pi Pico (MicroPython).
# Wiring: DIN=GP19 (SPI0 MOSI), CLK=GP18 (SPI0 SCK), CS=GP17, DC=GP20, RST=GP21, BUSY=GP22.
from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.ssd1675a import SSD1675AMinimal

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)               # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
busy = MicroPythonPin(Pin(22, Pin.IN))                               # Create BUSY pin, (pin=22) → InputPin
connection = DisplayConnection(spi, cs, dc, res, busy,
                               reset_pulse_us=10000)                 # Create display connection, (spi, cs, dc, res, busy, reset_pulse_us=200 µs)

epd = SSD1675AMinimal(connection)                         # Create SSD1675A driver, (connection, width=160, height=296, busy_timeout_ms=30000 ms)
epd.clear(SSD1675AMinimal.WHITE)                                      # Fill framebuffer, (color=WHITE)
epd.set_pixel(10, 10, SSD1675AMinimal.BLACK)                          # Set one pixel, (x, y, color=BLACK)
for x in range(20, 120):
    epd.set_pixel(x, 40, SSD1675AMinimal.RED)                         # Set one pixel, (x, y, color=BLACK)
epd.show()                                                           # Refresh panel (blocks for several seconds), () → None
epd.sleep()                                                          # Enter deep sleep, () → None
