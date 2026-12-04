from periph.connection.i2c_auto import I2CConnection
from periph.chips.magnetometer.mag3110 import MAG3110Minimal
import time

connection = I2CConnection(0x0E)                                         # Create I²C connection, (addr=0x0E) → Connection
sensor = MAG3110Minimal(connection)                                      # Create MAG3110 driver, check WHO_AM_I, start 80 Hz, (connection) → None

while True:
    x, y, z = sensor.read_field()                                        # Read magnetic field, () → (x µT, y µT, z µT)
    print('X=%.1f uT  Y=%.1f uT  Z=%.1f uT' % (x, y, z))
    time.sleep(0.2)
