# ST7032 minimal example: Newhaven NHD-C0216CiZ (2 x 16, 3.3 V, I2C 0x3E) on a Raspberry Pi Pico (MicroPython).
# Wiring: SDA=GP4, SCL=GP5 (I2C0), RST=3V3; 4.7 kOhm pull-ups; booster capacitors on C1+/C1-/VOUT as on the module.
from periph.connection.i2c_auto import I2CConnection
from periph.connection.charlcd_i2c import I2CCharLcdConnection
from periph.chips.display.st7032 import ST7032Minimal

connection = I2CCharLcdConnection(I2CConnection(0x3E))               # Create I2C character LCD link, (connection)

lcd = ST7032Minimal(connection)                                      # Create ST7032 driver, (connection)

lcd.print_at(0, 0, "Hello, Periph!")                                 # Write text, (col, row, text)
lcd.print_at(0, 1, "ST7032 I2C 0x3E")                                 # Write text, (col, row, text)
