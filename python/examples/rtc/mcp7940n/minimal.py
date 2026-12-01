"""Minimal example for the MCP7940N — set and read the real-time clock.

Constructs the driver, sets a known time (which also starts the oscillator,
off after power-up) and prints the date and time once per second.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.mcp7940n import MCP7940NMinimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = MCP7940NMinimal(connection)                        # Create MCP7940N driver, (connection)
rtc.set_datetime(2027, 1, 1, 5, 12, 0, 0)               # Write date/time and start the oscillator, (year, month, day, weekday, hour, minute, second) → None

for _ in range(10):
    year, month, day, weekday, hour, minute, second = rtc.get_datetime()  # Read date/time, () → (year, month, day, weekday, hour, minute, second)
    print('{:04d}-{:02d}-{:02d} {:02d}:{:02d}:{:02d} weekday {}'.format(
        year, month, day, hour, minute, second, weekday))
    time.sleep(1)
