import time
from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.pcf2116 import PCF2116Full

connection = I2CConnection(0x3A)
lcd = PCF2116Full(connection)                             # Create PCF2116 driver, (connection, layout=LAYOUT_2X24, generator=False)
lcd.configure(PCF2116Full.LAYOUT_2X24)                    # Function set, (layout, generator=False)

# --- Define the degree sign and a heart ---
# Two user characters in CGRAM; they are written to the display as codes 0 and 1.
degree = [0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00]
heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00]
lcd.create_char(0, degree)                                # Define user character, (index 0..15, rows[8])
lcd.create_char(1, heart)                                 # Define user character, (index 0..15, rows[8])

# --- Static title line ---
lcd.clear()                                               # Clear display, ()
lcd.print_at(0, 0, "Periph PCF2116 status")               # Write text, (col, row, text)

# --- Uptime counter once per second ---
# Row 1 shows the counter, a temperature with the degree sign and a heart.
for seconds in range(10):
    lcd.set_cursor(0, 1)                                  # Move cursor, (col, row)
    lcd.write("Up %3d s  21.5" % seconds)                 # Write text at the cursor, (text)
    lcd.write_char(0)                                     # Write raw character code, (code)
    lcd.write("C ")                                       # Write text at the cursor, (text)
    lcd.write_char(1)                                     # Write raw character code, (code)
    time.sleep(1)

# --- Scroll the display ---
# The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
for _ in range(8):
    lcd.shift_display(False)                              # Shift display, (right)
    time.sleep(0.2)
for _ in range(8):
    lcd.shift_display(True)                               # Shift display, (right)
    time.sleep(0.2)
lcd.home()                                                # Return home, ()

# --- Cursor and blink ---
lcd.set_cursor(21, 0)                                     # Move cursor, (col, row)
lcd.cursor(True, False)                                   # Cursor, (on, blink=False)
time.sleep(1.5)
lcd.cursor(True, True)                                    # Cursor, (on, blink=False)
time.sleep(1.5)
lcd.cursor(False, False)                                  # Cursor, (on, blink=False)

lcd.clear()                                               # Clear display, ()
lcd.display(False)                                        # Display on/off, (on)
