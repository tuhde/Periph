from periph.connection.i2c_auto import I2CConnection
from periph.chips.magnetometer.mag3110 import MAG3110Full

connection = I2CConnection(0x0E)                                         # Create I²C connection, (addr=0x0E) → Connection
# The FXMS3110CD variant answers at 0x0F; the same driver works there.
sensor = MAG3110Full(connection)                                         # Create MAG3110 driver, check WHO_AM_I, start 80 Hz, (connection) → None
# Defaults: ACTIVE at 80 Hz / OSR 16 (CTRL_REG1 = 0x01), automatic sensor resets (CTRL_REG2 = 0x80).

print(hex(sensor.who_am_i()))                                            # Device ID, () → int (0xC4)
print(sensor.read_field())                                               # Read magnetic field, () → (x µT, y µT, z µT)
# Waits for ZYXDR, then burst-reads OUT_X_MSB … OUT_Z_LSB; 0.10 µT/LSB.
print(sensor.read_raw())                                                 # Raw counts, () → (x, y, z)
# Signed 16-bit counts; ±10000 counts = ±1000 µT.
print(sensor.heading())                                                  # Compass heading, () → float degrees 0–360
# atan2(y, x); the board must be level (no tilt compensation).
print(sensor.read_temperature())                                         # Die temperature, () → float °C
# 1 °C/LSB with an untrimmed offset.
print(hex(sensor.read_status()))                                         # DR_STATUS, () → int
print(sensor.poll_interrupt())                                           # ZYXDR flag, () → bool
sensor.set_rate(10, 32)                                                  # Data rate, (odr_hz, oversampling=16: 16/32/64/128) → None
# Nearest ODR = 80 / 2^(DR + OS) Hz; the chip passes through STANDBY.
print(sensor.get_rate())                                                 # Data rate, () → (odr_hz, oversampling)
sensor.set_rate(80)
sensor.set_fast_read(True)                                               # Fast read, (on: bool) → None
# Only the MSB registers are read: 256 counts (25.6 µT) resolution.
print(sensor.read_raw())
sensor.set_fast_read(False)
sensor.set_offsets(100, -200, 50)                                        # User offsets, (x, y, z counts ±10000) → None
print(sensor.get_offsets())                                              # User offsets, () → (x, y, z counts)
sensor.set_offsets(0, 0, 0)
sensor.set_raw_mode(True)                                                # Raw mode, (raw: bool) → None
# RAW = 1 ignores the user offsets (the factory calibration stays applied).
sensor.set_raw_mode(False)
print(sensor.calibrate_offsets(200))                                     # Hard-iron calibration, (samples=100) → (x, y, z counts)
# Rotate the board while it samples; (max + min) / 2 is stored in the offset registers.
sensor.standby()                                                         # STANDBY, () → None
print(sensor.trigger())                                                  # Triggered measurement, () → (x µT, y µT, z µT)
# One measurement from STANDBY (TM = 1); the chip returns to STANDBY.
sensor.active()                                                          # ACTIVE, () → None
sensor.sensor_reset()                                                    # Magnetic sensor reset, () → None
# Mag_RST: restores the sensor after a field above full scale; waits until it self-clears.
sensor.on_interrupt(lambda x, y, z: print('INT1', x, y, z))              # Data-ready callback, (callback, int_pin=None) → None
# Uses connection.int_pin on INT1 when present, otherwise a polling task at the ODR period.
sensor.off_interrupt()                                                   # Stop callbacks, () → None
