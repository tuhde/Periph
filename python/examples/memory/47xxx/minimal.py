from periph.connection.i2c_auto import I2CConnection
from periph.chips.memory._47xxx import EERAM47XXXMinimal
import time

connection = I2CConnection(0x50, reg_bytes=2)                                         # Create I2C connection, (addr=0x50, reg_bytes=2) → Connection
ram = EERAM47XXXMinimal(connection)                                                   # Create 47XXX driver, (connection, size=512) → None

counter = 0
while True:
    ram.write_byte(0x0000, counter)                                                   # Write a single byte, (address 0–size-1, value 0–255) → None
    value = ram.read_byte(0x0000)                                                     # Read a single byte, (address 0–size-1) → int
    print('Stored:', value)
    counter = (counter + 1) & 0xFF
    time.sleep(1)
