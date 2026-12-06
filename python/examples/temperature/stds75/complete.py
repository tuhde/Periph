"""Complete example for the STDS75 — exercise every method in the public API.

Constructs the Full driver, reads the temperature and raw count, reads and
writes CONF, sets the resolution, programs the TOS/THYS limits, fault tolerance, polarity and
thermostat mode, shuts the device down and wakes it, and subscribes to OS events.
The power-on defaults are restored at the end.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.stds75 import STDS75Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = STDS75Full(connection)                           # Create STDS75 Full driver, (connection)
                                                         # reads CONF once into a shadow copy

t = sensor.read_temperature()                            # Read temperature, () → float °C
                                                         # decodes TEMP, two's-complement word / 256
print('temperature {:.3f} °C'.format(t))
print('raw', sensor.read_raw())                          # Read raw count, () → int
                                                         # signed 16-bit value, raw / 256 = °C

print('config 0x{:02X}'.format(sensor.read_config()))    # Read CONF, () → int
                                                         # reset value 0x00
sensor.write_config(0x00)                                # Write CONF, (value) → None
                                                         # bit 7 is forced to 0

sensor.set_tos(30.0)                                     # Set TOS, (celsius) → None
                                                         # rounded to 0.0625 °C, clamped to -55..+125 °C
sensor.set_thys(28.0)                                   # Set THYS, (celsius) → None
                                                         # rounded to 0.0625 °C, clamped to -55..+125 °C
print('TOS', sensor.get_tos())                           # Read TOS, () → float °C
                                                         # 12 bits, 0.0625 °C per LSB
print('THYS', sensor.get_thys())                       # Read THYS, () → float °C
                                                         # 12 bits, 0.0625 °C per LSB

sensor.set_resolution(12)                                # Set resolution, (bits) → None
                                                         # RC1:RC0, 9..12 bits (LSB 0.5 .. 0.0625 °C)
print('resolution', sensor.get_resolution())             # Read resolution, () → int
print('conversion time', sensor.conversion_time())       # Read conversion time, () → float s
                                                         # 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 / 12 bit
sensor.set_resolution(9)                                 # Set resolution, (bits) → None

sensor.set_fault_tolerance(2)                                # Set fault tolerance, (count) → None
                                                         # 1, 2, 4 or 6 consecutive conversions
sensor.set_polarity(False)                            # Set OS/INT polarity, (active_high) → None
                                                         # POL bit, False = active low
sensor.set_thermostat_mode(True)                                 # Set thermostat mode, (interrupt) → None
                                                         # M bit, True = interrupt mode

sensor.shutdown()                                        # Shut down, () → None
                                                         # SD bit, TEMP keeps its last value
print('shutdown', sensor.is_shutdown())                  # Read shutdown state, () → bool
                                                         # CONF bit 0
sensor.wake()                                            # Wake, () → None
                                                         # first result after one conversion time
time.sleep(0.2)


def on_os(temperature):
    print('OS at {:.3f} °C'.format(temperature))


sensor.on_interrupt(on_os)                               # Subscribe to OS, (callback, int_pin=None) → None
                                                         # callback(temperature_c)
print('OS active', sensor.poll_interrupt())              # Poll the alert model, () → bool
                                                         # reads TEMP (resets an interrupt-mode OS), TOS, THYS
time.sleep(3)
sensor.off_interrupt()                                   # Unsubscribe, () → None
                                                         # stop delivery

sensor.write_config(0x00)                                # Write CONF, (value) → None
                                                         # back to the power-on default
sensor.set_tos(80.0)                                     # Set TOS, (celsius) → None
sensor.set_thys(75.0)                                   # Set THYS, (celsius) → None
