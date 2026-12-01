"""Demo for the VEML7700 — daylight logger.

Prints the device ID, then once per second for 30 s the auto-ranged lux and
the WHITE count with the selected gain and integration time; sets a
threshold window around the current value with persistence 4 and prints the
threshold flags while you cover and uncover the sensor; finally shows the
slow refresh of power-saving mode 4 and shuts the sensor down.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.light.veml7700 import VEML7700Full, I2C_ADDRESS, FLAG_LOW, FLAG_HIGH

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = VEML7700Full(connection)                        # Create VEML7700 Full driver, (connection)

print('ID 0x{:04X}'.format(sensor.read_id()))            # Read the ID register, () → int

# --- Daylight logger ---
# auto_range() picks the gain and integration time that keep the count in
# 1000–30000, so the same code works from a dark room to direct sunlight.
for _ in range(30):
    lux = sensor.auto_range()                            # Auto range, () → float lx
    white = sensor.read_white()                          # Read WHITE count, () → int
    print('{:10.2f} lx  white {:5d}  gain x{}  {} ms'.format(
        lux, white,
        sensor.get_gain(),                               # Gain, () → float
        sensor.get_integration_time()))                  # Integration time, () → int ms
    time.sleep(1)

# --- Threshold window ---
# The VEML7700 has no interrupt pin: crossing the window sets flags in
# ALS_INT, which the driver polls. Persistence 4 ignores brief flickers.
raw = sensor.read_raw()                                  # Read ALS count, () → int
low, high = raw // 2, min(65535, raw * 2)
sensor.set_thresholds(low, high)                         # Threshold window, (low, high) → None
sensor.set_persistence(4)                                # Persistence, (count) → None
sensor.enable_threshold_flags(True)                      # Threshold flags, (enable) → None
print('window {}..{} counts: cover and uncover the sensor'.format(
    *sensor.get_thresholds()))                           # Threshold window, () → (low, high)
for _ in range(20):
    flags = sensor.read_interrupt_flags()                # Threshold flags, () → int
    state = 'below' if flags & FLAG_LOW else 'above' if flags & FLAG_HIGH else 'inside'
    print('count {:5d}  flags 0x{:04X}  {}'.format(sensor.read_raw(), flags, state))
    time.sleep(0.5)
sensor.enable_threshold_flags(False)

# --- Power saving ---
# Mode 4 refreshes the result only every few seconds and draws a few µA.
sensor.set_power_saving(4)                               # Power saving, (mode, enable=True) → None
print('power-saving mode 4: the value updates every few seconds')
for _ in range(10):
    print('{:.2f} lx'.format(sensor.read_lux()))         # Read illuminance, () → float lx
    time.sleep(1)
sensor.set_power_saving(4, False)

# --- Shutdown ---
# In shutdown the sensor draws 0.5 µA and keeps the last value readable.
sensor.shutdown()                                        # Shut down, () → None
print('shut down, last value {:.2f} lx'.format(sensor.read_lux()))
