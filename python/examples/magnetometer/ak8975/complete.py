from periph.connection.i2c_auto import I2CConnection
from periph.chips.magnetometer.ak8975 import AK8975Full
import time

connection = I2CConnection(0x0C)                                         # Create I²C connection, (addr=0x0C) → Connection
# Address 0x0C + (CAD1 << 1 | CAD0); the CSB pin must be tied to VID for I²C.
sensor = AK8975Full(connection)                                          # Create AK8975 driver, check WIA, read fuse-ROM sensitivity, (connection) → None
# The chip stays in power-down; every read starts a single measurement.

print(hex(sensor.who_am_i()))                                            # Device ID, () → int (0x48)
print(hex(sensor.info()))                                                # AKM device information, () → int
print(sensor.read_sensitivity())                                         # Fuse-ROM sensitivity values, () → (asax, asay, asaz)
print(sensor.read_field())                                               # Measure magnetic field, () → (x µT, y µT, z µT)
# Single measurement (CNTL ← 0x01), waits for DRDY (≤ 9 ms); raises AK8975Error on HOFL / DERR / timeout.
print(sensor.read_raw())                                                 # Raw counts, () → (x, y, z)
# Signed counts without the sensitivity adjustment.
print(sensor.read_status())                                              # Status flags, () → (drdy, hofl, derr)
# Reading ST2 clears DRDY.
print(sensor.heading(2.5))                                               # Compass heading, (declination_deg=0.0) → float degrees 0–360
# Board flat: atan2(y, x) plus the declination.
print(sensor.self_test())                                                # Self-test, () → (passed, (x, y, z))
# Internal magnetic source; passes for |X|, |Y| ≤ 100 and −1000 ≤ Z ≤ −300 counts.
sensor.set_offset(1.0, -2.0, 0.5)                                        # Hard-iron offset, (x, y, z µT) → None
print(sensor.get_offset())                                               # Hard-iron offset, () → (x, y, z µT)
sensor.set_offset(0, 0, 0)
print(sensor.calibrate(5.0))                                             # Min/max calibration, (seconds=10.0) → (x, y, z µT)
# Rotate the board while it runs; the offset is stored and subtracted by read_field.
print(sensor.poll_interrupt())                                           # DRDY flag, () → bool
sensor.on_interrupt(lambda x, y, z: print('DRDY', x, y, z))              # Subscribe to DRDY, (callback(x, y, z), int_pin=None) → None
# Rising edge on the DRDY pin (connection.int_pin), otherwise polled every 5 ms.
time.sleep(1)
sensor.off_interrupt()                                                   # Unsubscribe, () → None
sensor.power_down()                                                      # Power-down mode, () → None
# sensor.disable_i2c(True)                                               # Disable I²C until power cycle, (confirm) → None
# Irreversible without a power cycle.
