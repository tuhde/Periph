# PCD8544 minimal example: an 84 x 48 Nokia 5110 LCD module on a Raspberry Pi Pico (MicroPython).
# Wiring: DIN=GP19 (SPI0 MOSI), CLK=GP18 (SPI0 SCK), CE=GP17, DC=GP20, RST=GP21; VCC = 3V3.
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.pcd8544 import PCD8544Minimal

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)                # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create SCE (CE) pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES pin, (pin=21) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None)               # Create display connection, (spi, cs, dc, res, busy=None)

lcd = PCD8544Minimal(connection)                                     # Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7,
                                                                     # temp_coefficient=0 0..3); blank screen → raise contrast, black → lower it

lcd.clear()                                                          # Clear framebuffer, ()
for x in range(84):
    lcd.set_pixel(x, 0)                                              # Set pixel, (x 0..83, y 0..47, on=True)
    lcd.set_pixel(x, 47)                                             # Set pixel, (x 0..83, y 0..47, on=True)
    lcd.set_pixel(x, x // 2)                                         # Set pixel, (x 0..83, y 0..47, on=True)
for y in range(48):
    lcd.set_pixel(0, y)                                              # Set pixel, (x 0..83, y 0..47, on=True)
    lcd.set_pixel(83, y)                                             # Set pixel, (x 0..83, y 0..47, on=True)
lcd.show()                                                           # Send framebuffer to the display, ()
