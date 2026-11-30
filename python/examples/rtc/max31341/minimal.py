"""Minimal example for the MAX31341 — read the real-time clock.

Constructs the driver (which starts the oscillator if the chip is still in
its power-up state) and prints the date and time once per second.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.max31341 import MAX31341Minimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = MAX31341Minimal(connection)                        # Create MAX31341 driver, (connection)

for _ in range(10):
    year, month, day, weekday, hour, minute, second = rtc.get_datetime()  # Read date/time, () → (year, month, day, weekday, hour, minute, second)
    print('{:04d}-{:02d}-{:02d} {:02d}:{:02d}:{:02d} weekday {}'.format(
        year, month, day, hour, minute, second, weekday))
    time.sleep(1)
