"""Complete example for the PCF8577C — every API method once.

Calls every PCF8577CFull method once.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.pcf8577c import PCF8577CFull, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
time.sleep_ms(1)                                         # >= 1 ms after power-on
lcd = PCF8577CFull(connection)                            # Create PCF8577C driver, (connection)
                                                         # direct drive, bank A, all 32 segments off

lcd.write_segments(0x0000FFFF)              # Write all segments, (bits 32-bit mask) → None
                                            # S1–S16 on, S17–S32 off, one transaction
time.sleep(1.0)
lcd.set_segment(1, False)                   # Set segment, (segment 1–32, on=True) → None
                                            # S1 off, the shadow copy keeps the other 15
lcd.set_segment(32, True)                   # Set segment, (segment 1–32, on=True) → None
                                            # S32 on
time.sleep(1.0)
lcd.write_raw(bytes([0x7F, 0x00, 0x70, 0x00]))  # Write raw bank-A bytes, (data 1–4 bytes) → None
                                                # registers 0–3: S1–S7, none, S21–S23, none
time.sleep(1.0)
lcd.clear()                                 # Clear display, () → None
                                            # all 32 segments off
lcd.write_bank(1, 0x55555555)               # Load a display memory, (bank 0/1, bits 32-bit mask) → None
                                            # fills bank B while bank A stays displayed
lcd.show_bank(1)                            # Display a bank, (bank 0/1) → None
                                            # control byte only: flips to bank B, data untouched
time.sleep(1.0)
lcd.show_bank(0)                            # Display a bank, (bank 0/1) → None
                                            # back to bank A (blank)
lcd.set_mode(True)                          # Select drive mode, (duplex) → None
                                            # duplex: 64 segments on BP1 + BP2
lcd.write_duplex(0x0000FFFF, 0x7FFF0000)    # Write both backplanes, (bp1 mask, bp2 mask) → None
                                            # one 8-byte transaction, SBV advances by 1
lcd.set_segment_duplex(1, 2, True)          # Set duplex segment, (segment 1–32, backplane 1/2, on=True) → None
                                            # S1 on BP2
time.sleep(1.0)
lcd.set_mode(False)                         # Select drive mode, (duplex) → None
                                            # back to direct drive
lcd.set_subaddress(0)                       # Select cascade device, (subaddress 0–7) → None
                                            # V5:V3 of the next control bytes; no bus access
lcd.write_raw_at(0, bytes([0x0F, 0x00, 0x70, 0x00]))  # Write at a segment byte vector, (sbv 0–63, data) → None
                                                      # SBV 0 = device 0, register 0; +2 per byte in direct drive
lcd.output_expander(0x0000000F)             # Use outputs as expander, (bits 32-bit mask) → None
                                            # S1–S4 driven, same as write_segments
time.sleep(1.0)
lcd.clear()                                 # Clear display, () → None
                                            # all 32 segments off
