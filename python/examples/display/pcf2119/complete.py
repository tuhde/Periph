import time
from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.pcf2119 import PCF2119Full

connection = I2CConnection(0x3A)
# vlcd = 5.0 V switches the internal LCD voltage generator on; use None with an external VLCD supply
# (a board without external supply shows nothing while vlcd is None).
lcd = PCF2119Full(connection, vlcd=5.0)                    # Create PCF2119 driver, (connection, variant=2119, charset="A", vlcd=None)

lcd.configure(PCF2119Full.LAYOUT_2_LINES)                  # Function set, (layout)
                                                           # layouts: LAYOUT_2_LINES, LAYOUT_1_LINE, LAYOUT_1_LINE_MUX9
print(lcd.rows, lcd.columns)                               # Current layout, () → int, int
lcd.set_vlcd(5.0)                                          # Character-mode LCD voltage, (volts=None) — 2.2 .. 6.5 V, None = generator off
lcd.set_icon_vlcd(5.0)                                     # Icon-mode LCD voltage, (volts=None)
lcd.set_voltage_multiplier(4)                              # HV generator stages, (stages 2..4)
lcd.set_temperature_coefficient(0)                         # Temperature coefficient, (level 0..3)
lcd.clear()                                                # Clear display, ()
                                                           # fills DDRAM with spaces, cursor to home (2 ms)
lcd.print_at(0, 0, "Complete example")                     # Write text, (col, row, text)
lcd.set_cursor(0, 1)                                       # Move cursor, (col, row)
lcd.write("Cursor + blink")                                # Write text at the cursor, (text)
lcd.cursor(True, True)                                     # Cursor, (on, blink=False)
time.sleep(2)
lcd.cursor(False, False)                                   # Cursor, (on, blink=False)

heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00]
arrow = [0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00]
lcd.create_char(8, heart)                                  # Define user character, (index 0..15, rows[8])
                                                           # 8 rows of 5 bits into CGRAM, address counter back where it was
lcd.create_char(9, arrow)                                  # Define user character, (index 0..15, rows[8])
lcd.clear()                                                # Clear display, ()
lcd.write_char(8)                                          # Write raw character code, (code)
lcd.write_chars(bytes([0x20, 0x41, 0x42, 0x43, 0x20, 9]))   # Write raw character codes, (codes)
time.sleep(2)

lcd.clear()                                                # Clear display, ()
lcd.set_entry_mode(True, False)                            # Entry mode, (increment, shift=False)
lcd.print_at(0, 0, "Shift display ->")                     # Write text, (col, row, text)
lcd.print_at(0, 1, "0123456789ABCDEF")                     # Write text, (col, row, text)
time.sleep(1)
for _ in range(6):
    lcd.shift_display(True)                                # Shift display, (right)
    time.sleep(0.3)
lcd.home()                                                 # Return home, () — undoes the display shift
lcd.shift_cursor(True)                                     # Shift cursor, (right)
time.sleep(1)

lcd.set_icon(0, True)                                      # Icon on/off, (index 0..159, on, blink=False)
lcd.set_icon(1, True, True)                                # Icon on/off, (index 0..159, on, blink=False)
lcd.set_icon_mode(False, True, False)                      # Icon control, (icons_only, blink=False, direct=False)
                                                           # direct=True must NOT be used with an external VLCD supply
time.sleep(1.5)
lcd.clear_icons()                                          # All icons off, ()
lcd.set_orientation(True, True)                            # Mirror columns / rows, (mirror_columns, mirror_rows)
time.sleep(1)
lcd.set_orientation(False, False)                          # Mirror columns / rows, (mirror_columns, mirror_rows)
lcd.set_screen(False)                                      # Split-screen column connection, (mirrored)

lcd.display(False)                                         # Display on/off, (on)
time.sleep(0.8)
lcd.display(True)                                          # Display on/off, (on)
lcd.reset_by_instruction()                                 # Re-run the initialisation sequence, ()
busy, address = lcd.read_busy()                            # Busy flag and address counter, () → bool, int
print(busy, address)                                       # needs a connection that can read
