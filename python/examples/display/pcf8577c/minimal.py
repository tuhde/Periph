"""Minimal example for the PCF8577C — walk one segment across the 32 outputs.

Constructs the driver with the defaults (direct drive, bank A, all segments off) and
lights S1…S32 one after the other.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.pcf8577c import PCF8577CMinimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
time.sleep_ms(1)                                         # >= 1 ms after power-on
lcd = PCF8577CMinimal(connection)                            # Create PCF8577C driver, (connection)

for s in range(1, 33):
    lcd.set_segment(s, True)                # Set segment, (segment 1–32, on=True) → None
    time.sleep(0.1)
    lcd.set_segment(s, False)               # Set segment, (segment 1–32, on=True) → None
lcd.clear()                                 # Clear display, () → None
