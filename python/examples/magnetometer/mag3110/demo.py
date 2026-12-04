from periph.connection.i2c_auto import I2CConnection
from periph.chips.magnetometer.mag3110 import MAG3110Full
import time

connection = I2CConnection(0x0E)                                         # Create I²C connection, (addr=0x0E) → Connection
sensor = MAG3110Full(connection)                                         # Create MAG3110 driver, check WHO_AM_I, start 80 Hz, (connection) → None

# --- Identity and die temperature ---
print('WHO_AM_I 0x%02x' % sensor.who_am_i())                             # Device ID, () → int (0xC4)
print('die temperature %.0f C' % sensor.read_temperature())              # Die temperature, () → float °C

# --- Hard-iron calibration ---
# Rotate the board slowly through all orientations: 800 samples at 80 Hz take 10 s.
print('rotate the board for 10 s ...')
offsets = sensor.calibrate_offsets(800)                                  # Hard-iron calibration, (samples=100) → (x, y, z counts)
print('stored offsets', offsets, 'counts')
print('offset registers', sensor.get_offsets())                          # User offsets, () → (x, y, z counts)

# --- Compass: every 200 ms for 20 s ---
# The Earth's field is 25–65 µT depending on the location.
for i in range(100):
    x, y, z = sensor.read_field()                                        # Read magnetic field, () → (x µT, y µT, z µT)
    strength = (x * x + y * y + z * z) ** 0.5
    heading = sensor.heading()                                           # Compass heading, () → float degrees 0–360
    print('%6.1f uT  heading %5.1f deg' % (strength, heading))
    time.sleep(0.2)

# --- Triggered measurement from STANDBY ---
# The chip measures once and drops back to STANDBY (only the digital blocks stay powered).
sensor.standby()                                                         # STANDBY, () → None
print('triggered', sensor.trigger())                                     # Triggered measurement, () → (x µT, y µT, z µT)
sensor.active()                                                          # ACTIVE, () → None

# --- Magnetic sensor reset ---
# Restores operation after a field above ±1000 µT (e.g. a magnet held close).
sensor.sensor_reset()                                                    # Magnetic sensor reset, () → None
print('after reset', sensor.read_field())
