"""Minimal example for the LM75B — print the temperature.

Constructs the driver with the defaults (no bus access at construction) and
reads the temperature once per second.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.lm75b import LM75BMinimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = LM75BMinimal(connection)                        # Create LM75B driver, (connection)

while True:
    t = sensor.read_temperature()                        # Read temperature, () → float °C
    print('{:.3f} °C'.format(t))
    time.sleep(1)
