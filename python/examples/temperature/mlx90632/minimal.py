"""Minimal example for the MLX90632 — print object and ambient temperature.

Constructs the driver with the defaults (continuous mode, the EEPROM refresh
rate, emissivity 1.0) and prints both temperatures once per second. The
connection uses 16-bit register addresses (reg_bytes=2).
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.mlx90632 import MLX90632Minimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS, reg_bytes=2)  # Create I²C connection, (bus, addr=0x3A, reg_bytes=2) → Connection
sensor = MLX90632Minimal(connection)                     # Create MLX90632 driver, (connection) → reads calibration

while True:
    obj, amb = sensor.read()                             # Read temperatures, () → (object_c, ambient_c) °C
    print('object {:.2f} °C  ambient {:.2f} °C'.format(obj, amb))
    time.sleep(1)
