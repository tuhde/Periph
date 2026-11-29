"""Minimal example for the VCNL4200 — read proximity and ambient light.

Constructs the driver with its defaults (ALS 50 ms, PS 16 bit, duty 1/160,
50 mA IRED) and prints the proximity counts and the illuminance five times a
second.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.light.vcnl4200 import VCNL4200Minimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = VCNL4200Minimal(connection)                     # Create VCNL4200 driver, (connection)

while True:
    proximity = sensor.read_proximity()                  # Read proximity, () → int counts
    lux = sensor.read_lux()                              # Read ambient light, () → float lux
    print('proximity {:5d}  {:8.1f} lx'.format(proximity, lux))
    time.sleep(0.2)
