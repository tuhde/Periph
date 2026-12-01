from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.sgp30 import SGP30Minimal
import time

connection = I2CConnection(0x58)                                         # Create I²C connection, (addr=0x58) → Connection
sensor = SGP30Minimal(connection)                                        # Create SGP30 driver, read serial ID, Init_air_quality, (connection) → None

while True:
    r = sensor.read()                                                    # Measure air quality, () → dict {co2eq_ppm ppm, tvoc_ppb ppb}
    print('CO2eq %d ppm  TVOC %d ppb' % (r['co2eq_ppm'], r['tvoc_ppb']))
    time.sleep(1)
