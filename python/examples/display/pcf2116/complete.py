import time
from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.pcf2116 import PCF2116Full

connection = I2CConnection(0x3A)
lcd = PCF2116Full(connection)                             # Create PCF2116 driver, (connection, layout=LAYOUT_2X24, generator=False)

lcd.configure(PCF2116Full.LAYOUT_2X24, False)             # Function set, (layout, generator=False)
                                                          # layouts: LAYOUT_1X24, LAYOUT_2X12, LAYOUT_2X24, LAYOUT_4X12
print(lcd.lines, lcd.columns)                             # Current layout, () → int, int
lcd.clear()                                               # Clear display, ()
                                                          # fills DDRAM with spaces, cursor to home (2 ms)
lcd.print_at(0, 0, "Complete example")                    # Write text, (col, row, text)
lcd.set_cursor(0, 1)                                      # Move cursor, (col, row)
lcd.write("Cursor + blink")                               # Write text at the cursor, (text)
lcd.cursor(True, True)                                    # Cursor, (on, blink=False)
time.sleep(2)
lcd.cursor(False, False)                                  # Cursor, (on, blink=False)

heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00]
arrow = [0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00]
lcd.create_char(0, heart)                                 # Define user character, (index 0..15, rows[8])
                                                          # 8 rows of 5 bits into CGRAM, address counter back to DDRAM 0
lcd.create_char(9, arrow)                                 # Define user character, (index 0..15, rows[8])
lcd.clear()                                               # Clear display, ()
lcd.set_cursor(0, 0)                                      # Move cursor, (col, row)
lcd.write("I ")                                           # Write text at the cursor, (text)
lcd.write_char(0)                                         # Write raw character code, (code)
lcd.write_chars(bytes([0x20, 0x41, 0x42, 0x43, 0x20, 9])) # Write raw character codes, (codes)
time.sleep(2)

lcd.clear()                                               # Clear display, ()
lcd.set_entry_mode(True, False)                           # Entry mode, (increment, shift=False)
lcd.print_at(0, 0, "Shift display ->")                    # Write text, (col, row, text)
lcd.print_at(0, 1, "0123456789ABCDEFGHIJKLMN")            # Write text, (col, row, text)
time.sleep(1)
for _ in range(6):
    lcd.shift_display(True)                               # Shift display, (right)
    time.sleep(0.3)
lcd.home()                                                # Return home, () — undoes the display shift
lcd.shift_cursor(True)                                    # Shift cursor, (right)
time.sleep(1)

lcd.display(False)                                        # Display on/off, (on)
time.sleep(0.8)
lcd.display(True)                                         # Display on/off, (on)
lcd.reset_by_instruction()                                # Initialisation by instruction, () datasheet Table 9
busy, address = lcd.read_busy()                           # Busy flag and address counter, () → bool, int
print(busy, address)                                      # needs a connection that can read
