from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.sps30 import SPS30Full

connection = I2CConnection(0x69)                                         # Create I²C connection, (addr=0x69) → Connection
# The module has the fixed address 0x69; SEL must be tied to GND before power-up.
sensor = SPS30Full(connection)                                           # Create SPS30 driver, start measurement, (connection) → None
# Reads the article code as a presence check, then starts the measurement (fan on).

print(sensor.article_code())                                             # Article code, () → str
# Pointer 0xD025, up to 32 ASCII characters, CRC-checked.
print(sensor.serial_number())                                            # Serial number, () → str
# Pointer 0xD033, up to 32 ASCII characters.
print(sensor.data_ready())                                               # Data-ready flag, () → bool
# Pointer 0x0202; set once per second in measurement mode.
print(sensor.read())                                                     # Mass concentrations, () → dict {pm1_0, pm2_5, pm4_0, pm10} µg/m³
# Polls the data-ready flag every 100 ms (up to 4 s), then reads 0x0300.
print(sensor.read_all())                                                 # All ten values, () → dict µg/m³, 1/cm³, µm
# Mass concentrations, number concentrations and the typical particle size.
print(sensor.read_number_concentration())                                # Number concentrations, () → dict {nc0_5 … nc10} 1/cm³
# Cumulative bins from 0.3 µm up to 0.5, 1.0, 2.5, 4.0 and 10 µm.
print(sensor.get_cleaning_interval())                                    # Auto-cleaning interval, () → int s
# Pointer 0x8004; default 604800 s (7 days), 0 = disabled.
sensor.set_cleaning_interval(604800)                                     # Set auto-cleaning interval, (seconds) → None
# Stored permanently in non-volatile memory; call rarely.
sensor.start_fan_cleaning()                                              # Manual fan cleaning, () → None
# Pointer 0x5607, measurement mode only; blocks for the 10 s cleaning.
print(sensor.read_word(0x0202).hex())                                    # Raw read, (pointer) → bytes
# Sets the pointer and reads one CRC-checked word.
sensor.write_command(0x0104)                                             # Raw write, (pointer, data=b'') → None
# Pointer plus data words; the driver appends a CRC to every word (here: Stop Measurement).
sensor.start()                                                           # Start measurement, () → None
# Pointer 0x0010 with argument 0x03 0x00; the fan starts.
sensor.stop()                                                            # Stop measurement, () → None
# Pointer 0x0104; back to Idle mode (fan off, < 8 mA).
sensor.reset()                                                           # Software reset, () → None
# Pointer 0xD304, waits 100 ms; the module comes back in Idle mode.
