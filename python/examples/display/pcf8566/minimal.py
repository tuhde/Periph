"""Minimal example for the PCF8566 — count on a 7-segment LCD.

Constructs the driver with the defaults (1:4 multiplex, 1/3 bias, display
enabled, RAM cleared) and shows a four-digit counter once per second.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.pcf8566 import PCF8566Minimal, SEVEN_SEG, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
time.sleep_ms(1)                                         # >= 1 ms after power-on
lcd = PCF8566Minimal(connection)                         # Create PCF8566 driver, (connection)

n = 0
while True:
    for pos in range(4):
        digit = (n // 10 ** (3 - pos)) % 10
        lcd.set_digit_7seg(pos, SEVEN_SEG[digit])        # Write one digit, (position 0–11, segments) → None
    print(n)
    n = (n + 1) % 10000
    time.sleep(1)
