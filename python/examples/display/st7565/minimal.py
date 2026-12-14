# ST7565 minimal example: a 128 x 64 monochrome LCD (EA DOGM128 or similar) on a Raspberry Pi Pico (MicroPython).
# Wiring: SI=GP19 (SPI0 MOSI), SCL=GP18 (SPI0 SCK), CS1B=GP17, A0=GP20, RSTB=GP21; VDD = 3V3.
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.st7565 import ST7565Minimal

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)                # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS1B pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create A0 (D/C) pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RSTB pin, (pin=21) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None)               # Create display connection, (spi, cs, dc, res, busy=None)

lcd = ST7565Minimal(connection)                                      # Create ST7565 driver, (connection, width=128, height=64, column_offset=4, bias=9,
                                                                     # regulation_ratio=6.5, contrast=22, booster=4, seg_reverse=False, com_reverse=True)

lcd.clear()                                                          # Clear framebuffer, ()
for x in range(128):
    lcd.set_pixel(x, 0)                                              # Set pixel, (x 0..127, y 0..63, on=True)
    lcd.set_pixel(x, 63)                                             # Set pixel, (x 0..127, y 0..63, on=True)
    lcd.set_pixel(x, x // 2)                                         # Set pixel, (x 0..127, y 0..63, on=True)
for y in range(64):
    lcd.set_pixel(0, y)                                              # Set pixel, (x 0..127, y 0..63, on=True)
    lcd.set_pixel(127, y)                                            # Set pixel, (x 0..127, y 0..63, on=True)
lcd.show()                                                           # Send framebuffer to the display, ()
