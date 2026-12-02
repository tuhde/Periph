from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.sgp40 import SGP40Minimal
import time

connection = I2CConnection(0x59)                                         # Create I²C connection, (addr=0x59) → Connection
sensor = SGP40Minimal(connection)                                        # Create SGP40 driver, read serial number, (connection) → None

while True:
    r = sensor.read()                                                    # Measure VOC signal, () → dict {voc_raw ticks, voc_index}
    print('raw %d  VOC index %d' % (r['voc_raw'], r['voc_index']))
    time.sleep(1)
