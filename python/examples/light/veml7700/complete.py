"""Complete example for the VEML7700 — exercise every method in the public API.

Reads lux, the raw ALS and WHITE counts and the device ID, sets gain,
integration time and persistence, programs the threshold window and its
flags, switches power saving, shuts the sensor down and wakes it, and
auto-ranges.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.light.veml7700 import VEML7700Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = VEML7700Full(connection)                        # Create VEML7700 Full driver, (connection)
                                                         # checks ID, gain ×1, 100 ms, powered on

print(hex(sensor.read_id()))                             # Read the ID register, () → int
                                                         # 0xC481 for the 0x10 part
print(sensor.read_lux())                                 # Read illuminance, () → float lx
                                                         # raw × resolution, linear
print(sensor.read_raw())                                 # Read ALS count, () → int
                                                         # 0–65535
print(sensor.read_white())                               # Read WHITE count, () → int
                                                         # 0–65535, no lux conversion
print(sensor.resolution())                               # Resolution, () → float lx per count
                                                         # 0.0672 at gain ×1, 100 ms

sensor.set_gain(2)                                       # Gain, (gain 0.125/0.25/1/2) → None
                                                         # waits two integration times
print(sensor.get_gain())                                 # Gain, () → float
                                                         # current ALS_GAIN
sensor.set_integration_time(200)                         # Integration time, (ms 25/50/100/200/400/800) → None
                                                         # waits two integration times
print(sensor.get_integration_time())                     # Integration time, () → int ms
                                                         # current ALS_IT
sensor.set_gain(1)                                       # Gain, (gain) → None
                                                         # back to the default
sensor.set_integration_time(100)                         # Integration time, (ms) → None
                                                         # back to the default

sensor.set_persistence(4)                                # Persistence, (count 1/2/4/8) → None
                                                         # crossings needed before a flag is set
sensor.set_thresholds(100, 20000)                        # Threshold window, (low, high) → None
                                                         # raw counts, ALS_WL / ALS_WH
print(sensor.get_thresholds())                           # Threshold window, () → (low, high)
                                                         # raw counts
sensor.enable_threshold_flags(True)                      # Threshold flags, (enable) → None
                                                         # ALS_INT_EN; no interrupt pin
time.sleep(0.5)
print(hex(sensor.read_interrupt_flags()))                # Threshold flags, () → int
                                                         # 0x8000 low, 0x4000 high
sensor.enable_threshold_flags(False)                     # Threshold flags, (enable) → None
                                                         # flags off again

sensor.set_power_saving(2)                               # Power saving, (mode 1–4, enable=True) → None
                                                         # refresh 1100 ms at 100 ms integration
sensor.set_power_saving(2, False)                        # Power saving, (mode, enable) → None
                                                         # back to continuous measurement

sensor.shutdown()                                        # Shut down, () → None
                                                         # ALS_SD = 1, 0.5 µA, last data kept
sensor.wake()                                            # Wake, () → None
                                                         # ALS_SD = 0, waits one integration time

print(sensor.auto_range())                               # Auto range, () → float lx
                                                         # keeps the count within 1000–30000
