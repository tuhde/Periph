"""Minimal example for the BU9796 — walk one lit segment across the LCD.

Constructs the driver with the defaults (1/8 duty, 1/4 bias, 80 Hz, EVR 0,
RAM cleared, display on) and lights one segment after another on COM0,
then clears the display.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.bu9796 import BU9796Minimal, I2C_ADDRESS, SEGMENTS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
lcd = BU9796Minimal(connection)                          # Create BU9796 driver, (connection)

for seg in range(SEGMENTS):
    lcd.set_segment(seg, 0, True)                        # Set one segment, (seg 0–14, com 0–7, on bool) → None
    print('segment', seg, 'on')
    time.sleep(0.2)
lcd.clear()                                              # Clear all segments, () → None
