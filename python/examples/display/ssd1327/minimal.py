# SSD1327 minimal example: 1.5" 128 x 128 16-gray OLED module (SSD1327) over I2C (MicroPython, Raspberry Pi Pico; also CircuitPython / Linux via i2c_auto).
# Wiring: SDA=GP4, SCL=GP5 (I2C0), VCC = 3V3, panel supply VCC (8-18 V) on the module; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). For 4-wire SPI use SSD1327SpiFull with a DisplayConnection (no BUSY). Minimal use: a gray ramp, a border and a diagonal.
from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.ssd1327 import SSD1327Minimal

connection = I2CConnection(0x3C)                         # Create I2C connection, (addr=0x3C)
lcd = SSD1327Minimal(connection)                         # Create SSD1327 driver, (connection, width=128, height=128, remap=0x00)

lcd.clear()                                              # Clear framebuffer, (gray 0..15 = 0)
for x in range(128):
    for y in range(8, 24):
        lcd.set_pixel(x, y, x // 8)                      # Set pixel, (x 0..127, y 0..127, gray 0..15 = 15)
    lcd.set_pixel(x, 0)                                  # Set pixel, (x 0..127, y 0..127, gray 0..15 = 15)
    lcd.set_pixel(x, 127)                                # Set pixel, (x 0..127, y 0..127, gray 0..15 = 15)
    lcd.set_pixel(x, x, 10)                              # Set pixel, (x 0..127, y 0..127, gray 0..15 = 15)
for y in range(128):
    lcd.set_pixel(0, y)                                  # Set pixel, (x 0..127, y 0..127, gray 0..15 = 15)
    lcd.set_pixel(127, y)                                # Set pixel, (x 0..127, y 0..127, gray 0..15 = 15)
lcd.show()                                               # Send framebuffer to the display, ()
