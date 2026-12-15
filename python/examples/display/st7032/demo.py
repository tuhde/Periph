# ST7032 demo example: Newhaven NHD-C0216CiZ (2 x 16, 3.3 V, I2C 0x3E) (MicroPython, Raspberry Pi Pico).
# Wiring: SDA=GP4, SCL=GP5 (I2C0), RST=3V3; 4.7 kOhm pull-ups; booster capacitors on C1+/C1-/VOUT as on the module.
import time
from periph.connection.i2c_auto import I2CConnection
from periph.connection.charlcd_i2c import I2CCharLcdConnection
from periph.chips.display.st7032 import ST7032Full

connection = I2CCharLcdConnection(I2CConnection(0x3E))               # Create I2C character LCD link, (connection)
lcd = ST7032Full(connection)                                         # Create ST7032 driver, (connection, lines=2, columns=16, supply=SUPPLY_3V3, contrast=None)

# --- Define the bar-graph glyphs ---
# Custom characters 0..4 are columns of 1..5 filled pixel columns, so a 16-character bar
# can show 80 steps with the eight CGRAM slots.
for g in range(5):
    pattern = (0x1F << (4 - g)) & 0x1F
    rows = [0 if r in (0, 7) else pattern for r in range(8)]
    lcd.create_char(g, rows)                                         # Define user character, (index 0..7, rows[8])

# --- Static title line ---
lcd.clear()                                                          # Clear display, ()
lcd.print_at(0, 0, "Periph ST7032")                                  # Write text, (col, row, text)

# --- Animate a progress bar on line 2 ---
# Each step fills 1/5 of a character cell; a full bar is 16 x 5 = 80 steps.
for step in range(81):
    lcd.set_cursor(0, 1)                                             # Move cursor, (col, row)
    for col in range(16):
        fill = step - col * 5                                        # pixel columns of this cell that are filled
        if fill >= 5:
            lcd.write_char(4)                                        # Write raw character code, (code)
        elif fill > 0:
            lcd.write_char(fill - 1)                                 # Write raw character code, (code)
        else:
            lcd.write_char(ord(" "))                                 # Write raw character code, (code)
    time.sleep(0.04)
time.sleep(1)

# --- Contrast sweep ---
# The contrast is set once in normal use; sweeping it shows the usable range of the module.
lcd.print_at(0, 0, "Contrast sweep ")                                # Write text, (col, row, text)
for c in range(0x18, 0x39):
    lcd.set_contrast(c)                                              # Set contrast, (value 0..63)
    time.sleep(0.08)
lcd.set_contrast(0x28)                                               # Set contrast, (value 0..63)
lcd.print_at(0, 0, "Periph ST7032   ")                               # Write text, (col, row, text)
time.sleep(1)

# --- Marquee: shift the whole display ---
lcd.print_at(0, 1, "Shifted display ")                               # Write text, (col, row, text)
for _ in range(8):
    lcd.shift_display(True)                                          # Shift display, (right)
    time.sleep(0.25)
lcd.return_home()                                                    # Return home, () — undoes the display shift

# --- Double-height message ---
lcd.clear()                                                          # Clear display, ()
lcd.set_double_height(True)                                          # Double height, (on)
lcd.print_at(0, 0, "Periph ST7032")                                  # Write text, (col, row, text)
time.sleep(3)
lcd.set_double_height(False)                                         # Double height, (on)
lcd.clear()                                                          # Clear display, ()
