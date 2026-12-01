"""Minimal example for the VEML6075 — read UVA, UVB and the UV index.

Constructs the driver with its defaults (100 ms integration, normal dynamic,
continuous mode) and prints the raw UVA/UVB counts and the compensated UV
index once a second.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.light.veml6075 import VEML6075Minimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = VEML6075Minimal(connection)                     # Create VEML6075 driver, (connection)

while True:
    result = sensor.read()                               # Read UV, () → {uva, uvb, uv_index}
    print('UVA {:5d}  UVB {:5d}  UV index {:5.2f}'.format(
        result['uva'], result['uvb'], result['uv_index']))
    time.sleep(1)
