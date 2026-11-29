from periph.connection.i2c_auto import I2CConnection
from periph.chips.comms.tea5767 import TEA5767Minimal
import time

connection = I2CConnection(0x60)
fm = TEA5767Minimal(connection, frequency_mhz=100.0)   # Create TEA5767 driver, (connection, frequency_mhz=100.0 MHz)

while True:
    freq = fm.seek(up=True)                             # Seek next station, (up=True) → float MHz or None
    if freq is None:
        fm.set_frequency(87.5)                          # Tune to frequency, (frequency_mhz MHz)
    else:
        print(freq, "MHz")
    time.sleep(3)
