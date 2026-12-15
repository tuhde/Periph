# ST7032 complete example: Newhaven NHD-C0216CiZ (2 x 16, 3.3 V, I2C 0x3E) (MicroPython, Raspberry Pi Pico).
# Wiring: SDA=GP4, SCL=GP5 (I2C0), RST=3V3; 4.7 kOhm pull-ups; booster capacitors on C1+/C1-/VOUT as on the module.
import time
from periph.connection.i2c_auto import I2CConnection
from periph.connection.charlcd_i2c import I2CCharLcdConnection
from periph.chips.display.st7032 import ST7032Full

connection = I2CCharLcdConnection(I2CConnection(0x3E))               # Create I2C character LCD link, (connection)

lcd = ST7032Full(connection)                                         # Create ST7032 driver, (connection, lines=2, columns=16, supply=SUPPLY_3V3, contrast=None)

lcd.clear()                                                          # Clear display, ()
                                                                     # writes spaces to all of DDRAM, cursor to home (2 ms)
lcd.print_at(0, 0, "Complete example")                               # Write text, (col, row, text)
lcd.set_cursor(0, 1)                                                 # Move cursor, (col, row)
lcd.write("Cursor + blink")                                          # Write text at the cursor, (text)
lcd.cursor(True, True)                                               # Cursor, (on, blink=False)
time.sleep(2)
lcd.cursor(False, False)                                             # Cursor, (on, blink=False)

heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00]
arrow = [0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00]
lcd.create_char(0, heart)                                            # Define user character, (index 0..7, rows[8])
                                                                     # 8 rows of 5 bits into CGRAM, DDRAM address restored
lcd.create_char(1, arrow)                                            # Define user character, (index 0..7, rows[8])
lcd.clear()                                                          # Clear display, ()
lcd.set_cursor(0, 0)                                                 # Move cursor, (col, row)
lcd.write("I ")                                                      # Write text at the cursor, (text)
lcd.write_char(0)                                                    # Write raw character code, (code)
lcd.write(" custom ")                                                # Write text at the cursor, (text)
lcd.write_char(1)                                                    # Write raw character code, (code)
time.sleep(2)

lcd.set_contrast(0x10)                                               # Set contrast, (value 0..63)
lcd.print_at(0, 1, "low contrast")                                   # Write text, (col, row, text)
time.sleep(1.5)
lcd.set_contrast(0x38)                                               # Set contrast, (value 0..63)
lcd.print_at(0, 1, "high contrast")                                  # Write text, (col, row, text)
time.sleep(1.5)
lcd.set_contrast(0x28)                                               # Set contrast, (value 0..63)
                                                                     # 0x28 = 40 is the 3.3 V preset
lcd.set_bias(False)                                                  # LCD bias, (quarter=False) 1/5 bias
lcd.set_follower(True, 4)                                            # Voltage follower, (on, ratio 0..7) 1 + Rb/Ra = 2
lcd.set_booster(True)                                                # Voltage booster, (on)

lcd.clear()                                                          # Clear display, ()
lcd.set_entry_mode(True, False)                                      # Entry mode, (increment, shift=False)
lcd.print_at(0, 0, "Shift display ->")                               # Write text, (col, row, text)
lcd.print_at(0, 1, "0123456789ABCDEF")                               # Write text, (col, row, text)
time.sleep(1)
for _ in range(6):
    lcd.shift_display(True)                                          # Shift display, (right)
    time.sleep(0.3)
lcd.return_home()                                                    # Return home, () — undoes the display shift
lcd.shift_cursor(True)                                               # Shift cursor, (right)
lcd.set_ddram_address(0x40)                                          # Set DDRAM address, (address)
time.sleep(1)

lcd.display(False)                                                   # Display on/off, (on)
time.sleep(0.8)
lcd.display(True)                                                    # Display on/off, (on)

lcd.set_osc_frequency(2)                                             # Internal oscillator, (value 0..7) lower frame frequency
lcd.set_osc_frequency(4)                                             # Internal oscillator, (value 0..7) 183 Hz reset value

lcd.clear()                                                          # Clear display, ()
lcd.print_at(0, 0, "Double height")                                  # Write text, (col, row, text)
lcd.set_double_height(True)                                          # Double height, (on)
                                                                     # one line of 16 characters, only row 0 is addressable
time.sleep(2)
lcd.set_double_height(False)                                         # Double height, (on)

lcd.icon(True)                                                       # ICON display, (on) — the reference module has no icons
lcd.write_icon(0, 0x10)                                              # Write ICON RAM, (address 0..15, value)
lcd.icon(False)                                                      # ICON display, (on)

lcd.send_command(0x0C)                                               # Send raw instruction, (byte)
lcd.send_data(ord("!"))                                              # Send raw data byte, (byte)
