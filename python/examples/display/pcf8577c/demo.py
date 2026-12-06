"""Demo example for the PCF8577C — segment walk with bank flip.

Segment walk with bank flip: lights S1…S32 one at a time, prepares a second image in bank B and
flips between the banks every 500 ms, then walks S1…S32 on both backplanes in duplex mode and clears the display.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.pcf8577c import PCF8577CFull, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
time.sleep_ms(1)                                         # >= 1 ms after power-on
lcd = PCF8577CFull(connection)                            # Create PCF8577C driver, (connection)

# --- Segment walk: light S1…S32 one at a time ---
# Each single-segment update changes the shadow copy and sends one 5-byte transaction.
for s in range(1, 33):
    lcd.set_segment(s, True)                # Set segment, (segment 1–32, on=True) → None
    time.sleep(0.05)
lcd.clear()                                 # Clear display, () → None

# --- Two images, flipped with the BANK bit ---
# Direct drive keeps two complete images (bank A = even, bank B = odd registers).
# Loading a bank does not change what is shown; flipping to it sends only the
# control byte, so the flip costs a single byte on the bus.
lcd.write_segments(0x55555555)              # Write all segments, (bits 32-bit mask) → None
lcd.write_bank(1, 0x2AAAAAAA)               # Load a display memory, (bank 0/1, bits 32-bit mask) → None
for i in range(0, 6):
    lcd.show_bank(i % 2)                    # Display a bank, (bank 0/1) → None
    time.sleep(0.5)
lcd.show_bank(0)                            # Display a bank, (bank 0/1) → None
lcd.clear()                                 # Clear display, () → None

# --- Duplex: walk S1…S32 on BP1, then on BP2 ---
# Duplex drive doubles the capacity to 64 segments; even registers drive BP1, odd BP2.
# The register layout is the same, so the data written above is still in place.
lcd.set_mode(True)                          # Select drive mode, (duplex) → None
for s in range(1, 33):
    lcd.set_segment_duplex(s, 1, True)      # Set duplex segment, (segment 1–32, backplane 1/2, on=True) → None
    time.sleep(0.05)
    lcd.set_segment_duplex(s, 1, False)     # Set duplex segment, (segment 1–32, backplane 1/2, on=True) → None
for s in range(1, 33):
    lcd.set_segment_duplex(s, 2, True)      # Set duplex segment, (segment 1–32, backplane 1/2, on=True) → None
    time.sleep(0.05)
    lcd.set_segment_duplex(s, 2, False)     # Set duplex segment, (segment 1–32, backplane 1/2, on=True) → None

# --- Finish: blank both backplanes, back to direct drive ---
lcd.write_duplex(0, 0)                      # Write both backplanes, (bp1 mask, bp2 mask) → None
lcd.set_mode(False)                         # Select drive mode, (duplex) → None
lcd.clear()                                 # Clear display, () → None
