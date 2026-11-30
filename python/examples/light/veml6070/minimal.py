from periph.connection.i2c_auto import I2CConnection
from periph.chips.light.veml6070 import VEML6070Minimal
import time

connection = I2CConnection(0x38)                                         # Create I²C connection, (addr=0x38) → Connection
connection_msb = I2CConnection(0x39)                                     # Create I²C connection, (addr=0x39) → Connection
sensor = VEML6070Minimal(connection, connection_msb)                     # Create VEML6070 driver, (connection, connection_msb) → None
sensor.init()                                                            # Start at 1T, ACK off, () → None

while True:
    time.sleep(0.2)                                                      # at least one refresh time (125 ms at RSET 300 kΩ)
    print('%d steps' % sensor.read_uva())                               # Read UVA, () → int steps
