from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.scd41 import SCD41Full

connection = I2CConnection(0x62)                                         # Create I²C connection, (addr=0x62) → Connection
# The sensor has the fixed address 0x62; keep the bus at 100 kHz or below.
sensor = SCD41Full(connection)                                           # Create SCD41 driver, stop, read serial, start periodic, (connection) → None
# Stops a measurement left running (500 ms), then starts the 5 s periodic mode.

print(hex(sensor.serial_number()))                                       # Serial number, () → int (48 bit)
# Command 0x3682; idle only, so the driver stops and restarts the measurement.
print(sensor.read())                                                     # Next sample, () → dict {co2_ppm, temperature_c, humidity_rh}
# Polls the data-ready status every 100 ms (up to 6 s), then reads 9 bytes with three CRCs.
print(sensor.read_co2())                                                 # CO₂ of a fresh sample, () → float ppm
# Each single-value call waits for its own sample (5 s).
print(sensor.read_temperature())                                         # Temperature of a fresh sample, () → float °C
# The temperature offset has already been subtracted.
print(sensor.read_humidity())                                            # Humidity of a fresh sample, () → float %RH
# Compensated for the temperature offset.
print(sensor.data_ready())                                               # New sample available, () → bool
# Command 0xE4B8; usually False right after a read.
while not sensor.data_ready():                                           # New sample available, () → bool
    pass
print(sensor.read_measurement())                                         # Sample without waiting, () → (co2_ppm, temperature_c, humidity_rh)
# Call after data_ready(); each sample can be read only once.

sensor.set_temperature_offset(4.0)                                       # Temperature offset, (kelvin 0–175) → None
# Idle only: stops (500 ms, the pending sample is lost), writes, restarts.
print(sensor.get_temperature_offset())                                   # Temperature offset, () → float K
# About 4.0 (65536/175 steps).
sensor.set_altitude(250)                                                 # Sensor altitude, (metres 0–65535) → None
# Pressure compensation from the altitude.
print(sensor.get_altitude())                                             # Sensor altitude, () → int m
# 250.
sensor.set_ambient_pressure(101325)                                      # Ambient pressure, (pressure_pa) → None
# Sent as 1013 hPa; allowed during measurement, overrides the altitude until reinit().
sensor.set_auto_calibration(True)                                        # Automatic self-calibration, (enabled) → None
# ASC is on by default and needs fresh air (≈ 400 ppm) once a week.
print(sensor.get_auto_calibration())                                     # Automatic self-calibration, () → bool
# True.
# print(sensor.force_recalibration(420))                                 # Forced recalibration, (ppm) → int correction ppm
# Only after > 3 minutes in a known, homogeneous concentration.
# sensor.persist_settings()                                              # Store settings in the EEPROM, () → None
# At least 2000 write cycles; use sparingly.
# sensor.factory_reset()                                                 # Factory reset, () → None
# Erases the stored settings and the calibration history.

sensor.stop_periodic()                                                   # Stop measuring, () → None
# Command 0x3F86, waits 500 ms.
print(sensor.measure_single_shot())                                      # Single-shot measurement, () → (co2_ppm, temperature_c, humidity_rh)
# Command 0x219D in idle mode, blocks 5 s; discard the first two after power-up.
print(sensor.measure_single_shot_rht_only())                             # Single-shot T/RH only, () → (temperature_c, humidity_rh)
# Command 0x2196, blocks 50 ms; CO₂ is not measured.
sensor.start_low_power_periodic()                                        # Low-power periodic mode, () → None
# A sample about every 30 s; read() then waits up to 35 s.
print(sensor.read())                                                     # Next sample, () → dict
# First low-power sample.
sensor.start_periodic()                                                  # Standard periodic mode, () → None
# Stops the low-power mode first, then a sample every 5 s.
print(sensor.self_test())                                                # Self test, () → bool
# Blocks 10 s; True means no malfunction.
print(hex(sensor.read_word(0xE4B8)))                                     # Raw read, (command) → int
# Writes the command, waits 1 ms, reads one word and checks its CRC.
sensor.write_word(0xE000, 1013)                                          # Raw write, (command, value) → None
# Appends the argument and its CRC; no idle handling.
sensor.reinit()                                                          # Reload settings from the EEPROM, () → None
# Unsaved settings (offset, altitude, pressure) are discarded.
print(sensor.read())                                                     # Next sample, () → dict
# First sample after the reinit.
