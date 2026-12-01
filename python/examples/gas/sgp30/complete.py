from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.sgp30 import SGP30Full

connection = I2CConnection(0x58)                                         # Create I²C connection, (addr=0x58) → Connection
# The sensor has the fixed address 0x58 and is a 1.8 V device (level-shift on 3.3 V hosts).
sensor = SGP30Full(connection)                                           # Create SGP30 driver, read serial ID, Init_air_quality, (connection) → None
# The serial ID read is the presence check; Init_air_quality starts the 15 s initialisation phase.

print(hex(sensor.serial_id()))                                           # Serial ID, () → int (48 bit)
# Command 0x3682, three CRC-checked words.
print(hex(sensor.feature_set()))                                         # Feature set, () → int
# Command 0x202F, e.g. 0x0020.
print(sensor.self_test())                                                # Self-test, () → bool
# Command 0x2032, 220 ms; a production test that disturbs the algorithm, so re-init afterwards.
sensor.init_air_quality()                                                # Init_air_quality, () → None
# Command 0x2003; the next 15 s return 400 ppm / 0 ppb.
print(sensor.read())                                                     # Measure air quality, () → dict {co2eq_ppm, tvoc_ppb}
# Command 0x2008, waits 12 ms; call once per second.
print(sensor.read_co2eq())                                               # CO₂eq, () → int ppm
# One air-quality measurement, CO₂eq word only.
print(sensor.read_tvoc())                                                # TVOC, () → int ppb
# One air-quality measurement, TVOC word only.
print(sensor.read_raw())                                                 # Raw signals, () → (h2_signal, ethanol_signal)
# Command 0x2050, 25 ms; ln(c/c_ref) = (s_ref - s_out) / 512.
baseline = sensor.get_baseline()                                         # Baseline, () → (co2eq, tvoc)
# Command 0x2015; store it in non-volatile memory.
sensor.set_baseline(baseline[0], baseline[1])                            # Restore baseline, (co2eq, tvoc) → None
# Command 0x201E; the driver sends TVOC first, only valid after Init_air_quality.
sensor.set_humidity(11.57)                                               # Absolute humidity, (absolute_humidity_g_m3) → None
# Command 0x2061, 8.8 fixed point; 0 turns the compensation off.
print(sensor.set_humidity_from_rh(50.0, 25.0))                           # Humidity from RH and T, (humidity_rh, temperature_c) → float g/m³
# About 11.5 g/m³ at 50 %RH and 25 °C.
print(hex(sensor.read_word(0x202F)))                                     # Raw read, (command) → int
# Writes the command, waits 10 ms, reads one CRC-checked word.
sensor.write_command(0x2061, bytes([0x0B, 0x92]))                        # Raw write, (command, data) → None
# The driver appends a CRC to every parameter word.
# sensor.soft_reset(I2CConnection(0x00))                                 # General-call soft reset, (general_call) → None
# Resets every general-call device on the bus, then re-runs Init_air_quality; dedicated buses only.
