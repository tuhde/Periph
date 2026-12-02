from periph.connection.i2c_auto import I2CConnection
from periph.chips.magnetometer.ak8975 import AK8975Full
import time

connection = I2CConnection(0x0C)                                         # Create I²C connection, (addr=0x0C) → Connection
sensor = AK8975Full(connection)                                          # Create AK8975 driver, check WIA, read fuse-ROM sensitivity, (connection) → None

# --- Identity ---
print('WIA 0x%02x, INFO 0x%02x' % (sensor.who_am_i(), sensor.info()))    # Device ID, () → int / AKM information, () → int
print('sensitivity ASAX/Y/Z', sensor.read_sensitivity())                 # Fuse-ROM values, () → (asax, asay, asaz)

# --- Self-test ---
# The internal magnetic source must give |X|, |Y| <= 100 and -1000 <= Z <= -300 counts.
passed, counts = sensor.self_test()                                      # Self-test, () → (bool, (x, y, z))
print('self-test', 'PASSED' if passed else 'FAILED', counts)

# --- Hard-iron calibration ---
# Rotate the board slowly in all directions for 10 s.
print('rotate the board for 10 s ...')
print('offset', sensor.calibrate(10.0))                                  # Min/max calibration, (seconds=10.0) → (x, y, z µT)

# --- Digital compass: 5 Hz for 20 s ---
for i in range(100):
    x, y, z = sensor.read_field()                                        # Measure magnetic field, () → (x µT, y µT, z µT)
    strength = (x * x + y * y + z * z) ** 0.5
    heading = sensor.heading(0.0)                                        # Compass heading, (declination_deg=0.0) → float degrees
    if i % 5 == 0:
        print('%6.1f uT  heading %5.1f deg' % (strength, heading))
    time.sleep(0.2)

# --- Status flags: DRDY clears when ST2 is read ---
sensor.read_field()
print('status flags (drdy, hofl, derr):', sensor.read_status())          # Status flags, () → (drdy, hofl, derr)
print('after reading ST2:', sensor.read_status())

# --- DRDY interrupt (pin if wired, else polled every 5 ms) ---
print('poll_interrupt', sensor.poll_interrupt())                         # DRDY flag, () → bool
sensor.on_interrupt(lambda x, y, z: print('DRDY  %.1f %.1f %.1f uT' % (x, y, z)))   # Subscribe to DRDY, (callback(x, y, z), int_pin=None) → None
time.sleep(1)
sensor.off_interrupt()                                                   # Unsubscribe, () → None
sensor.set_offset(0, 0, 0)                                               # Hard-iron offset, (x, y, z µT) → None
print('offset', sensor.get_offset())                                     # Hard-iron offset, () → (x, y, z µT)
sensor.power_down()                                                      # Power-down mode, () → None
