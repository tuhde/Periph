"""Minimal example for the ITG3200 — print the angular rates.

Constructs the driver (writes ±2000 °/s, 256 Hz low-pass, 1 kHz output rate and
the X-gyro PLL clock) and reads the rates once per 100 ms.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.gyroscope.itg3200 import ITG3200Minimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
gyro = ITG3200Minimal(connection)                        # Create ITG3200 driver, (connection)

while True:
    x, y, z = gyro.read_gyro()                           # Read angular rates, () → (x, y, z) °/s
    print('x={:.2f} y={:.2f} z={:.2f} °/s'.format(x, y, z))
    time.sleep(0.1)
