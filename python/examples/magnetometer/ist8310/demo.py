from periph.connection.i2c_auto import I2CConnection
from periph.chips.magnetometer.ist8310 import IST8310Full
import time

connection = I2CConnection(0x0E)                                         # Create I²C connection, (addr=0x0E) → Connection
sensor = IST8310Full(connection)                                         # Create IST8310 driver, check WAI, set defaults, (connection, rst_pin=None) → None

# --- Identity ---
print('WAI 0x%02x' % sensor.who_am_i())                                  # Device ID, () → int (0x10)

# --- Hard-iron calibration ---
# Rotate the board slowly through all orientations for 10 s.
print('rotate the board for 10 s ...')
print('offset', sensor.calibrate(10.0))                                  # Min/max calibration, (seconds=10.0) → (x, y, z µT)
print('stored offset', sensor.get_offset())                              # Hard-iron offset, () → (x, y, z µT)

# --- Digital compass: 5 Hz for 20 s ---
for i in range(100):
    x, y, z = sensor.read_field()                                        # Measure magnetic field, () → (x µT, y µT, z µT)
    strength = (x * x + y * y + z * z) ** 0.5
    heading = sensor.heading(0.0)                                        # Compass heading, (declination_deg=0.0) → float degrees
    if i % 5 == 0:
        print('%6.1f uT  heading %5.1f deg' % (strength, heading))
    time.sleep(0.2)

# --- Averaging and noise at rest ---
# Keep the board still: the spread of 20 raw X readings shrinks with more averaging.
for n in (1, 4, 16):
    sensor.set_averaging(n, n)                                           # Averaging, (xz_samples, y_samples: 1/2/4/8/16) → None
    xs = [sensor.read_raw()[0] for _ in range(20)]                       # Raw counts, () → (x, y, z)
    print('%2dx averaging: X spread %d counts' % (n, max(xs) - min(xs)))

# --- Status flags ---
print('data ready', sensor.data_ready(), 'overrun', sensor.data_overrun())   # DRDY flag, () → bool / DOR flag, () → bool

# --- Soft reset restores the defaults (16x averaging) ---
sensor.soft_reset()                                                      # Software reset, () → None
sensor.set_offset(0, 0, 0)                                               # Hard-iron offset, (x, y, z µT) → None
print('after reset', sensor.read_field())
# reset_pin() pulses RSTN instead; it needs an OutputPin passed as rst_pin.
