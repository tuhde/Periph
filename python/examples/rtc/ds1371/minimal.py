"""Minimal example for the DS1371 — read the binary seconds counter.

Constructs the driver with the power-up defaults (oscillator running,
watchdog/alarm counter disabled) and prints the counter and its UTC
date/time once per second.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.ds1371 import DS1371Minimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = DS1371Minimal(connection)                          # Create DS1371 driver, (connection)

for _ in range(10):
    seconds = rtc.get_seconds()                          # Read 32-bit counter, () → int s since 1970-01-01 UTC
    year, month, day, weekday, hour, minute, second = rtc.get_datetime()  # Read UTC date/time, () → (year, month, day, weekday, hour, minute, second)
    print('{}  {:04d}-{:02d}-{:02d}T{:02d}:{:02d}:{:02d}Z'.format(
        seconds, year, month, day, hour, minute, second))
    time.sleep(1)
