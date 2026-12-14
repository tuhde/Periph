# Two-row status display on a 16 x 2 module behind a PCF8574 backpack.
# Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
import time
from periph.connection.i2c_auto import I2CConnection
from periph.connection.charlcd_pcf8574 import PCF8574CharLcdConnection
from periph.chips.display.hd44780 import HD44780Full

connection = PCF8574CharLcdConnection(I2CConnection(0x27))  # Create backpack link, (connection, rs=0, rw=1, e=2, backlight=3, d4=4, d5=5, d6=6, d7=7)
# 4-bit parallel instead (R/W to GND), any OutputPin:
#   connection = ParallelCharLcdConnection(rs, e, d4, d5, d6, d7, backlight=None)
# Native I2C controller (AiP31068, RW1063):
#   connection = I2CCharLcdConnection(I2CConnection(0x3E))
lcd = HD44780Full(connection)                             # Create HD44780 driver, (connection, columns=16, rows=2, rom='A00', tall_font=False)

# --- Load the bar-graph characters ---
# CGRAM characters 0..4 have 1..5 pixel columns filled from the left, so a progress bar
# can grow one pixel column at a time.
for index in range(5):
    pattern = (0x1F << (4 - index)) & 0x1F
    lcd.create_char(index, [pattern] * 8)                 # Define user character, (index 0..7, rows[8])

# --- Title ---
# The degree, ohm and micro signs prove that the ROM variant matches the module.
lcd.print_at(0, 0, "Status 25°C Ω µ")                     # Write text, (col, row, text)

# --- Progress bar, ten updates per second ---
# 16 cells of 5 columns give 80 steps.
for step in range(81):
    full_cells = step // 5
    lcd.set_cursor(0, 1)                                  # Move cursor, (col, row)
    for _ in range(full_cells):
        lcd.write_char(4)                                 # Write raw character code, (code)
    if step % 5:
        lcd.write_char(step % 5 - 1)                      # Write raw character code, (code)
    time.sleep(0.1)

# --- Scroll the title away and switch the backlight off ---
for _ in range(16):
    lcd.shift_display(False)                              # Shift display, (right)
    time.sleep(0.2)
lcd.clear()                                               # Clear display, ()
lcd.backlight(False)                                      # Backlight, (on)
