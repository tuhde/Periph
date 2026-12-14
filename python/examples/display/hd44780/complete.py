# Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
import time
from periph.connection.i2c_auto import I2CConnection
from periph.connection.charlcd_pcf8574 import PCF8574CharLcdConnection
from periph.chips.display.hd44780 import HD44780Full

# Other links:
#   I2CCharLcdConnection(I2CConnection(0x3E))            AiP31068 / RW1063 (0x3C..0x3F)
#   ParallelCharLcdConnection(rs, e, d4, d5, d6, d7)     4-bit GPIO, R/W tied to GND
connection = PCF8574CharLcdConnection(I2CConnection(0x27))  # Create backpack link, (connection, rs=0, rw=1, e=2, backlight=3, d4=4, d5=5, d6=6, d7=7)
lcd = HD44780Full(connection)                             # Create HD44780 driver, (connection, columns=16, rows=2, rom='A00', tall_font=False)

lcd.clear()                                               # Clear display, ()
                                                          # spaces to all DDRAM, cursor to (0, 0) (5 ms)
lcd.print_at(0, 0, "Complete example")                    # Write text, (col, row, text)
                                                          # mapped to the ROM variant, one cell per code point
lcd.set_cursor(0, 1)                                      # Move cursor, (col, row)
                                                          # out-of-range positions are ignored
lcd.write("21°C 4.7µF")                                   # Write text at the cursor, (text)
                                                          # ° and µ exist in the A00 ROM
lcd.write_char(0xF4)                                      # Write raw character code, (code)
                                                          # 0xF4 is the ohm sign in A00
time.sleep(2)

lcd.cursor(True, True)                                    # Cursor, (on, blink=False)
                                                          # underline cursor plus blinking block
time.sleep(2)
lcd.cursor(False)                                         # Cursor, (on, blink=False)

heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00]
lcd.create_char(0, heart)                                 # Define user character, (index 0..7, rows[8])
                                                          # 8 rows of 5 bits into CGRAM, DDRAM address restored
lcd.clear()                                               # Clear display, ()
lcd.write("I ")                                           # Write text at the cursor, (text)
lcd.write_char(0)                                         # Write raw character code, (code)
                                                          # codes 0..7 show the CGRAM characters
time.sleep(2)

lcd.home()                                                # Return home, ()
                                                          # address 0 and display shift undone, DDRAM kept
lcd.shift_cursor(True)                                    # Move cursor, (right)
                                                          # one cell without writing
lcd.set_ddram_address(16)                                 # Raw DDRAM address, (address 0x00..0x7F)
                                                          # first cell right of the visible window
lcd.write("hidden text")                                  # Write text at the cursor, (text)
for _ in range(16):
    lcd.shift_display(False)                              # Shift display, (right)
                                                          # scrolls every row, DDRAM unchanged
    time.sleep(0.2)
lcd.home()                                                # Return home, ()

lcd.set_entry_mode(False, False)                          # Entry mode, (increment, shift)
                                                          # the cursor now moves left after each character
lcd.print_at(15, 1, "desrever")                           # Write text, (col, row, text)
lcd.set_entry_mode(True, False)                           # Entry mode, (increment, shift)
time.sleep(2)

lcd.send_command(0x0C)                                    # Raw instruction, (byte)
                                                          # display on, cursor off; bypasses address tracking
lcd.set_cursor(0, 0)                                      # Move cursor, (col, row)
lcd.send_data(0x2A)                                       # Raw data byte, (byte)
                                                          # writes '*' at the cursor
time.sleep(1)

lcd.display(False)                                        # Display on/off, (on)
                                                          # DDRAM content is kept
time.sleep(0.8)
lcd.display(True)                                         # Display on/off, (on)
lcd.backlight(False)                                      # Backlight, (on)
time.sleep(0.8)
lcd.backlight(True)                                       # Backlight, (on)
