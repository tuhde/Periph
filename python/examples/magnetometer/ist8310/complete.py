from periph.connection.i2c_auto import I2CConnection
from periph.chips.magnetometer.ist8310 import IST8310Full

connection = I2CConnection(0x0E)                                         # Create I²C connection, (addr=0x0E) → Connection
# Address 0x0C + CAD pins: 0x0C (both VSS) … 0x0F (both VDD); floating CAD pins give 0x0E.
sensor = IST8310Full(connection)                                         # Create IST8310 driver, check WAI, set defaults, (connection, rst_pin=None) → None
# Defaults: 16-sample averaging (AVGCNTL = 0x24), normal pulse duration (PDCNTL = 0xC0).

print(hex(sensor.who_am_i()))                                            # Device ID, () → int (0x10)
print(sensor.read_field())                                               # Measure magnetic field, () → (x µT, y µT, z µT)
# Single measurement (CNTL1 ← 0x01), waits for DRDY (≤ 50 ms); raises IST8310Error on timeout.
print(sensor.read_raw())                                                 # Raw counts, () → (x, y, z)
# Signed 16-bit counts, 3.3 LSB/µT.
print(sensor.heading(2.5))                                               # Compass heading, (declination_deg=0.0) → float degrees 0–360
# Sensor plane level: atan2(y, x) plus the declination.
print(sensor.data_ready())                                               # DRDY flag, () → bool
print(sensor.data_overrun())                                             # Data-overrun flag, () → bool
sensor.set_averaging(4, 4)                                               # Averaging, (xz_samples, y_samples: 1/2/4/8/16) → None
# More samples lower the noise at the cost of a longer measurement.
sensor.set_offset(1.0, -2.0, 0.5)                                        # Hard-iron offset, (x, y, z µT) → None
print(sensor.get_offset())                                               # Hard-iron offset, () → (x, y, z µT)
sensor.set_offset(0, 0, 0)
print(sensor.calibrate(5.0))                                             # Min/max calibration, (seconds=10.0) → (x, y, z µT)
# Rotate the board while it runs; the offset is stored and subtracted by read_field.
sensor.soft_reset()                                                      # Software reset, () → None
# CNTL2 SRST, waits 50 ms and re-applies the defaults (16× averaging).
# sensor.reset_pin()                                                     # Pulse RSTN, () → None
# Needs an OutputPin on RSTN passed as rst_pin to the constructor.
