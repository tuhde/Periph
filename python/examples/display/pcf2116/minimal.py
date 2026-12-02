from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.pcf2116 import PCF2116Minimal

connection = I2CConnection(0x3A)
lcd = PCF2116Minimal(connection)                          # Create PCF2116 driver, (connection) 2 x 24, display on, cursor off

lcd.print_at(0, 0, "Hello, Periph!")                       # Write text, (col, row, text)
lcd.print_at(0, 1, "PCF2116 2 x 24")                       # Write text, (col, row, text)
print('===DONE: 0 passed, 0 failed===')
