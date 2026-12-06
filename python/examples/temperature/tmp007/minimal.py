"""Minimal example for the TMP007 — print the object and die temperature.

Constructs the driver (it checks the device ID and keeps the power-on
configuration) and reads both temperatures once per second.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.tmp007 import TMP007Minimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = TMP007Minimal(connection)                       # Create TMP007 driver, (connection)

while True:
    t_obj = sensor.object_temperature()                  # Read object temperature, () → float °C
    t_die = sensor.die_temperature()                     # Read die temperature, () → float °C
    print('object {:.2f} °C, die {:.2f} °C'.format(t_obj, t_die))
    time.sleep(1)
