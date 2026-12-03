"""Complete example for the LM75B — exercise every method in the public API.

Constructs the Full driver, reads the temperature and raw count, reads and
writes Conf, programs the Tos/Thyst thresholds, fault queue, OS polarity and
OS mode, shuts the device down and wakes it, and subscribes to OS events.
The power-on defaults are restored at the end.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.lm75b import LM75BFull, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = LM75BFull(connection)                           # Create LM75B Full driver, (connection)
                                                         # reads Conf once into a shadow copy

t = sensor.read_temperature()                            # Read temperature, () → float °C
                                                         # decodes Temp, 11 bits, 0.125 °C two's complement
print('temperature {:.3f} °C'.format(t))
print('raw', sensor.read_raw())                          # Read raw count, () → int
                                                         # signed 11-bit count, 0.125 °C per LSB

print('config 0x{:02X}'.format(sensor.read_config()))    # Read Conf, () → int
                                                         # reset value 0x00
sensor.write_config(0x00)                                # Write Conf, (value) → None
                                                         # bits 7:5 are forced to 0

sensor.set_tos(30.0)                                     # Set Tos, (celsius) → None
                                                         # rounded to 0.5 °C, clamped to -55..+125 °C
sensor.set_thyst(28.0)                                   # Set Thyst, (celsius) → None
                                                         # rounded to 0.5 °C, clamped to -55..+125 °C
print('Tos', sensor.get_tos())                           # Read Tos, () → float °C
                                                         # 9 bits, 0.5 °C per LSB
print('Thyst', sensor.get_thyst())                       # Read Thyst, () → float °C
                                                         # 9 bits, 0.5 °C per LSB

sensor.set_fault_queue(2)                                # Set fault queue, (count) → None
                                                         # 1, 2, 4 or 6 consecutive conversions
sensor.set_os_polarity(False)                            # Set OS polarity, (active_high) → None
                                                         # OS_POL bit, False = active low
sensor.set_os_mode(True)                                 # Set OS mode, (interrupt) → None
                                                         # OS_COMP_INT bit, True = interrupt mode

sensor.shutdown()                                        # Shut down, () → None
                                                         # SHUTDOWN bit, Temp keeps its last value
print('shutdown', sensor.is_shutdown())                  # Read shutdown state, () → bool
                                                         # Conf bit 0
sensor.wake()                                            # Wake, () → None
                                                         # next result after <= 100 ms
time.sleep(0.1)


def on_os(temperature):
    print('OS at {:.3f} °C'.format(temperature))


sensor.on_interrupt(on_os)                               # Subscribe to OS, (callback, int_pin=None) → None
                                                         # callback(temperature_c)
print('OS active', sensor.poll_interrupt())              # Poll the OS model, () → bool
                                                         # reads Temp (resets an interrupt-mode OS), Tos, Thyst
time.sleep(3)
sensor.off_interrupt()                                   # Unsubscribe, () → None
                                                         # stop delivery

sensor.write_config(0x00)                                # Write Conf, (value) → None
                                                         # back to the power-on default
sensor.set_tos(80.0)                                     # Set Tos, (celsius) → None
sensor.set_thyst(75.0)                                   # Set Thyst, (celsius) → None
