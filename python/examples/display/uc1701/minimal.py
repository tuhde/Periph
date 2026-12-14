# UC1701 minimal example: a 102 x 64 monochrome LCD (EA DOGS102) on a Raspberry Pi Pico (MicroPython).
# Wiring: SDA=GP19 (SPI0 MOSI), SCK=GP18 (SPI0 SCK), CS0=GP17, CD=GP20, RST=GP21; VDD2/3 = 3V3.
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.uc1701 import UC1701Minimal

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)                # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create CD (A0) pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RST pin, (pin=21) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None)               # Create display connection, (spi, cs, dc, res, busy=None)

lcd = UC1701Minimal(connection)                                        # Create UC1701 driver, (connection, width=102, height=64, column_offset=30, bias=9,
                                                                     # resistor_ratio=7, contrast=16, seg_reverse=True, com_reverse=False)

lcd.clear()                                                          # Clear framebuffer, ()
for x in range(102):
    lcd.set_pixel(x, 0)                                              # Set pixel, (x 0..101, y 0..63, on=True)
    lcd.set_pixel(x, 63)                                             # Set pixel, (x 0..101, y 0..63, on=True)
    lcd.set_pixel(x, x // 2)                                         # Set pixel, (x 0..101, y 0..63, on=True)
for y in range(64):
    lcd.set_pixel(0, y)                                              # Set pixel, (x 0..101, y 0..63, on=True)
    lcd.set_pixel(101, y)                                            # Set pixel, (x 0..101, y 0..63, on=True)
lcd.show()                                                           # Send framebuffer to the display, ()
