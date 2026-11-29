from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.scd40 import SCD40Minimal

connection = I2CConnection(0x62)                                         # Create I²C connection, (addr=0x62) → Connection
sensor = SCD40Minimal(connection)                                        # Create SCD40 driver, stop, read serial, start periodic, (connection) → None

while True:
    r = sensor.read()                                                    # Wait for the next sample, () → dict {co2_ppm ppm, temperature_c °C, humidity_rh %RH}
    print('CO2 %.0f ppm  %.2f C  %.1f %%RH' % (r['co2_ppm'], r['temperature_c'], r['humidity_rh']))
