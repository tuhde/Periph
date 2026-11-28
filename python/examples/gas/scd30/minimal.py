from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.scd30 import SCD30Minimal

connection = I2CConnection(0x61)                                         # Create I²C connection, (addr=0x61) → Connection
sensor = SCD30Minimal(connection)                                        # Create SCD30 driver, read firmware/interval, start measuring, (connection) → None

while True:
    r = sensor.read()                                                    # Wait for the next sample, () → dict {co2_ppm ppm, temperature_c °C, humidity_rh %RH}
    print('CO2 %.0f ppm  %.2f C  %.1f %%RH' % (r['co2_ppm'], r['temperature_c'], r['humidity_rh']))
