"""Minimal example for the MLX90640 — print the thermal image statistics.

Constructs the driver with the defaults (chess pattern, 2 Hz per subpage,
18-bit ADC, emissivity 1.0), reads a complete 24 × 32 frame and prints the
minimum, maximum and centre temperature plus the ambient temperature. The
connection uses 16-bit register addresses (reg_bytes=2).
"""

from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.mlx90640 import MLX90640Minimal, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS, reg_bytes=2)  # Create I²C connection, (bus, addr=0x33, reg_bytes=2) → Connection
sensor = MLX90640Minimal(connection)                     # Create MLX90640 driver, (connection) → reads the EEPROM

while True:
    frame = sensor.read_frame()                          # Read frame, () → list[float] 768 °C, row-major 24 × 32
    valid = [t for t in frame if t == t]
    print('min {:.1f} °C  max {:.1f} °C  centre {:.1f} °C  ambient {:.1f} °C'.format(
        min(valid), max(valid), frame[12 * 32 + 16],
        sensor.read_ambient()))                          # Read ambient, () → float °C
