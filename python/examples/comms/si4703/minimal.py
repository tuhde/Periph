from periph.connection.i2c_auto import I2CConnection
from periph.chips.comms.si4703 import Si4703Minimal
import time

# The chip must have been reset into 2-wire mode since power-on:
# Si4703Minimal.reset_2wire(rst_pin, sdio_pin) before creating the I2C bus,
# or breakout wiring that straps GPIO1/GPIO3 high.
connection = I2CConnection(0x10)
fm = Si4703Minimal(connection, frequency_mhz=100.0, volume=8)   # Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=False)

while True:
    freq = fm.seek(up=True)                             # Seek to next station, (up=True) → float or None
    if freq is not None:
        print(freq, "MHz")
    time.sleep(3)
