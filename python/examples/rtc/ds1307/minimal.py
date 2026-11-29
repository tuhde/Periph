"""Minimal example for the DS1307 — read the calendar clock.

Constructs the driver with the defaults (one presence read, no writes) and
prints the time to stdout once per second. The DS1307 runs from 5 V; pull
the I²C lines up to the host's 3.3 V.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.ds1307 import DS1307Minimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)    # DS1307: standard mode only
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = DS1307Minimal(connection)                          # Create DS1307 driver, (connection)

for _ in range(10):
    year, month, day, weekday, hour, minute, second = rtc.get_datetime()  # Read calendar clock, () → (year, month, day, weekday, hour, minute, second)
    print('{:04d}-{:02d}-{:02d} {:02d}:{:02d}:{:02d}'.format(
        year, month, day, hour, minute, second))
    time.sleep(1)
