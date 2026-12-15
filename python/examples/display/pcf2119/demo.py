import time
from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.pcf2119 import PCF2119Full

connection = I2CConnection(0x3A)
# vlcd = 5.0 V switches the internal LCD voltage generator on; use None with an external VLCD supply
# (a board without external supply shows nothing while vlcd is None).
lcd = PCF2119Full(connection, vlcd=5.0)                    # Create PCF2119 driver, (connection, variant=2119, charset="A", vlcd=None)

lcd.configure(PCF2119Full.LAYOUT_2_LINES)                  # Function set, (layout)

# --- Define the degree sign and a heart ---
# Two user characters in CGRAM (codes 8 and 9; codes 0..7 share the icon patterns).
degree = [0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00]
heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00]
lcd.create_char(8, degree)                                 # Define user character, (index 0..15, rows[8])
lcd.create_char(9, heart)                                  # Define user character, (index 0..15, rows[8])

# --- Static title line ---
lcd.clear()                                                # Clear display, ()
lcd.print_at(0, 0, "Periph PCF2119")                       # Write text, (col, row, text)

# --- Uptime counter once per second ---
# Row 1 shows the counter, a temperature with the degree sign and a heart.
for seconds in range(10):
    lcd.set_cursor(0, 1)                                   # Move cursor, (col, row)
    lcd.write("Up %3d s 21.5" % seconds)                   # Write text at the cursor, (text)
    lcd.write_char(8)                                      # Write raw character code, (code)
    lcd.write("C")                                         # Write text at the cursor, (text)
    lcd.write_char(9)                                      # Write raw character code, (code)
    time.sleep(1)

# --- Light the first 10 icons one by one ---
# A module without icon segments shows nothing for the icon steps.
for i in range(10):
    lcd.set_icon(i, True)                                  # Icon on/off, (index 0..159, on, blink=False)
    time.sleep(0.2)

# --- Let one icon blink ---
lcd.set_icon(3, True, True)                                # Icon on/off, (index 0..159, on, blink=False)
lcd.set_icon_mode(False, True, False)                      # Icon control, (icons_only, blink=False, direct=False)
time.sleep(3)
lcd.set_icon_mode(False, False, False)                     # Icon control, (icons_only, blink=False, direct=False)

# --- Scroll the display ---
# The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
for _ in range(8):
    lcd.shift_display(False)                               # Shift display, (right)
    time.sleep(0.2)
for _ in range(8):
    lcd.shift_display(True)                                # Shift display, (right)
    time.sleep(0.2)
lcd.home()                                                 # Return home, ()

# --- Rotate by 180 degrees and back ---
lcd.set_orientation(True, True)                            # Mirror columns / rows, (mirror_columns, mirror_rows)
time.sleep(2)
lcd.set_orientation(False, False)                          # Mirror columns / rows, (mirror_columns, mirror_rows)

lcd.clear_icons()                                          # All icons off, ()
lcd.clear()                                                # Clear display, ()
lcd.display(False)                                         # Display on/off, (on)
