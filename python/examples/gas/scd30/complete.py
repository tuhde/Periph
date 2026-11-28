from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.scd30 import SCD30Full

connection = I2CConnection(0x61)                                         # Create I²C connection, (addr=0x61) → Connection
# The module has the fixed address 0x61; the bus must support clock stretching (≤ 100 kHz).
sensor = SCD30Full(connection)                                           # Create SCD30 driver, read firmware/interval, start measuring, (connection) → None
# Starts the continuous measurement without pressure compensation; stored settings are kept.

print(sensor.firmware_version())                                         # Firmware version, () → (major, minor)
# Command 0xD100.
print(sensor.read())                                                     # Next sample, () → dict {co2_ppm, temperature_c, humidity_rh}
# Polls the data-ready status, then reads 18 bytes with six CRCs.
print(sensor.read_co2())                                                 # CO₂ of a fresh sample, () → float ppm
# Each single-value call waits for its own sample (one interval).
print(sensor.read_temperature())                                         # Temperature of a fresh sample, () → float °C
# The temperature offset has already been subtracted.
print(sensor.read_humidity())                                            # Humidity of a fresh sample, () → float %RH
# Compensated for the temperature offset.
print(sensor.data_ready())                                               # New sample available, () → bool
# Command 0x0202; usually False right after a read.
print(sensor.read_measurement())                                         # Current sample without waiting, () → (co2_ppm, temperature_c, humidity_rh)
# Call after data_ready(); otherwise the values may be stale.

sensor.stop()                                                            # Stop measuring, () → None
# Command 0x0104.
sensor.start(101325)                                                     # Start measuring, (pressure_pa=0 or 70000–140000) → None
# Pressure compensation with 1013 mbar; overrides the altitude until the next start.
sensor.start()                                                           # Start measuring, (pressure_pa=0) → None
# 0 switches the pressure compensation off again.

sensor.set_interval(5)                                                   # Measurement interval, (seconds 2–1800) → None
# Stored in non-volatile memory; read() waits up to the interval plus 1 s.
print(sensor.get_interval())                                             # Measurement interval, () → int s
# 5.
sensor.set_interval(2)                                                   # Measurement interval, (seconds 2–1800) → None
# Back to the default.
sensor.set_auto_calibration(False)                                       # Automatic self-calibration, (enabled) → None
# ASC needs fresh air (≈ 400 ppm) regularly; off is the module default.
print(sensor.get_auto_calibration())                                     # Automatic self-calibration, () → bool
# False.
print(sensor.get_forced_calibration())                                   # FRC reference, () → int ppm
# 400 unless a forced recalibration was applied.
# sensor.set_forced_calibration(420)                                     # Forced recalibration, (ppm 400–2000) → None
# Only at a known reference concentration after ≥ 2 minutes of stable measurement.
sensor.set_temperature_offset(1.5)                                       # Temperature offset, (kelvin 0–655.35) → None
# Compensates self-heating; sent in 0.01 K units.
print(sensor.get_temperature_offset())                                   # Temperature offset, () → float K
# 1.5.
sensor.set_altitude(250)                                                 # Altitude compensation, (metres) → None
# Used while no pressure is given to start().
print(sensor.get_altitude())                                             # Altitude compensation, () → int m
# 250.

print(hex(sensor.read_word(0x4600)))                                     # Raw read, (command) → int
# Writes the command, waits 3 ms, reads one word and checks its CRC.
sensor.write_word(0x4600, 2)                                             # Raw write, (command, value) → None
# Appends the argument and its CRC.
sensor.soft_reset()                                                      # Soft reset, () → None
# Waits 2 s and restarts the measurement; stored settings survive.
print(sensor.read())                                                     # Next sample, () → dict
# First sample after the reset.
