# Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
import time
from periph.connection.i2c_auto import I2CConnection
from periph.connection.charlcd_pcf8574 import PCF8574CharLcdConnection
from periph.chips.display.hd44780 import HD44780Minimal

connection = PCF8574CharLcdConnection(I2CConnection(0x27))  # Create backpack link, (connection, rs=0, rw=1, e=2, backlight=3, d4=4, d5=5, d6=6, d7=7)
lcd = HD44780Minimal(connection)                          # Create HD44780 driver, (connection, columns=16, rows=2, rom='A00')
lcd.print_at(0, 0, "Hello, world!")                       # Write text, (col, row, text)

seconds = 0
while True:
    lcd.set_cursor(0, 1)                                  # Move cursor, (col, row)
    lcd.write("Uptime %d s" % seconds)                    # Write text at the cursor, (text)
    seconds += 1
    time.sleep(1)
