"""Minimal example for the TSL2591 — read the illuminance.

Constructs the driver with its defaults (medium gain ≈ 25×, 100 ms
integration, continuous conversion) and prints the illuminance once a second.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.light.tsl2591 import TSL2591Minimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = TSL2591Minimal(connection)                      # Create TSL2591 driver, (connection)

while True:
    print('{:.2f} lx'.format(sensor.read()))             # Read illuminance, () → float lux
    time.sleep(1)
