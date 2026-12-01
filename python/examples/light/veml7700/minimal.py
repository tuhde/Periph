"""Minimal example for the VEML7700 — read the illuminance.

Constructs the driver with its defaults (gain ×1, 100 ms integration time,
power saving off) and prints the illuminance in lux once a second.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.light.veml7700 import VEML7700Minimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = VEML7700Minimal(connection)                     # Create VEML7700 driver, (connection)

while True:
    lux = sensor.read_lux()                              # Read illuminance, () → float lx
    print('{:.2f} lx'.format(lux))
    time.sleep(1)
