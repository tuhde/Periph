"""Minimal example for the PCF8573 — read the clock.

Constructs the driver with the defaults (24-hour time, no bus access at
init) and prints month, day, hour and minute to stdout once per second.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.pcf8573 import PCF8573Minimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = PCF8573Minimal(connection)                         # Create PCF8573 driver, (connection)

for _ in range(10):
    month, day, hour, minute = rtc.get_time()            # Read clock, () → (month, day, hour, minute)
    print('{:02d}-{:02d} {:02d}:{:02d}'.format(month, day, hour, minute))
    time.sleep(1)
