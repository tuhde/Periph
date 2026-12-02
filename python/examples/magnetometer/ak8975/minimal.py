from periph.connection.i2c_auto import I2CConnection
from periph.chips.magnetometer.ak8975 import AK8975Minimal
import time

connection = I2CConnection(0x0C)                                         # Create I²C connection, (addr=0x0C) → Connection
sensor = AK8975Minimal(connection)                                       # Create AK8975 driver, check WIA, read fuse-ROM sensitivity, (connection) → None

while True:
    x, y, z = sensor.read_field()                                        # Measure magnetic field, () → (x µT, y µT, z µT)
    print('X=%.1f uT  Y=%.1f uT  Z=%.1f uT' % (x, y, z))
    time.sleep(0.2)
