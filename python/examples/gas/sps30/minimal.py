from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.sps30 import SPS30Minimal

connection = I2CConnection(0x69)                                         # Create I²C connection, (addr=0x69) → Connection
sensor = SPS30Minimal(connection)                                        # Create SPS30 driver, start measurement, (connection) → None

while True:
    r = sensor.read()                                                    # Wait for next sample, () → dict {pm1_0, pm2_5, pm4_0, pm10} µg/m³
    print('PM1.0 %.1f  PM2.5 %.1f  PM4.0 %.1f  PM10 %.1f ug/m3' % (r['pm1_0'], r['pm2_5'], r['pm4_0'], r['pm10']))
