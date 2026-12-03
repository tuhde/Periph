"""Minimal example for the MLX90614 — print the object temperature.

Constructs the driver with the defaults (no bus access at construction) and
reads the object temperature once per second. The MLX90614 is an SMBus part:
keep the bus clock at 100 kHz or less.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.mlx90614 import MLX90614Minimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = MLX90614Minimal(connection)                     # Create MLX90614 driver, (connection, address=0x5A)

while True:
    t = sensor.read_object_temperature()                 # Read object temperature, () → float °C
    print('{:.2f} °C'.format(t))
    time.sleep(1)
