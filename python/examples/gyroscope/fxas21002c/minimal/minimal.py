from periph.connection.i2c_linux import I2CConnection
from periph.chips.gyroscope.fxas21002c import FXAS21002CMinimal

conn = I2CConnection(bus=1, addr=0x20)
gyro = FXAS21002CMinimal(conn)                                          # Create FXAS21002C driver, (connection)

while True:
    x, y, z = gyro.gyro()                                               # Read angular rate, () -> (float, float, float) rad/s
    print("x={:.3f} y={:.3f} z={:.3f} rad/s".format(x, y, z))
