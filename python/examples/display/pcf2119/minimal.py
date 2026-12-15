from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.pcf2119 import PCF2119Minimal

connection = I2CConnection(0x3A)
# vlcd = 5.0 V switches the internal LCD voltage generator on; use None with an external VLCD supply
# (a board without external supply shows nothing while vlcd is None).
lcd = PCF2119Minimal(connection, vlcd=5.0)                 # Create PCF2119 driver, (connection, variant=2119, charset="A", vlcd=None) 2 x 16, display on, cursor off

lcd.print_at(0, 0, "Hello, Periph!")                       # Write text, (col, row, text)
lcd.print_at(0, 1, "PCF2119 2 x 16")                       # Write text, (col, row, text)
print('===DONE: 0 passed, 0 failed===')
