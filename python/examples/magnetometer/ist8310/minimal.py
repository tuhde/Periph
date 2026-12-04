from periph.connection.i2c_auto import I2CConnection
from periph.chips.magnetometer.ist8310 import IST8310Minimal
import time

connection = I2CConnection(0x0E)                                         # Create I²C connection, (addr=0x0E) → Connection
sensor = IST8310Minimal(connection)                                      # Create IST8310 driver, check WAI, set 16× averaging, (connection) → None

while True:
    x, y, z = sensor.read_field()                                        # Measure magnetic field, () → (x µT, y µT, z µT)
    print('X=%.1f uT  Y=%.1f uT  Z=%.1f uT' % (x, y, z))
    time.sleep(0.2)
