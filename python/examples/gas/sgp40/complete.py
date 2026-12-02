from periph.connection.i2c_auto import I2CConnection
from periph.chips.gas.sgp40 import SGP40Full

connection = I2CConnection(0x59)                                         # Create I²C connection, (addr=0x59) → Connection
# The sensor has the fixed address 0x59 (no ID register; the serial number is the presence check).
sensor = SGP40Full(connection)                                           # Create SGP40 driver, read serial number, (connection) → None
# No measurement is started; the hotplate starts with the first read.

print(hex(sensor.serial_number()))                                       # Serial number, () → int (48 bit)
# Command 0x3682, three CRC-checked words.
print(sensor.self_test())                                                # Self-test, () → bool
# Command 0x280E, 320 ms; True if the result byte is 0xD4.
print(sensor.read())                                                     # Measure VOC signal, () → dict {voc_raw, voc_index}
# Command 0x260F with the stored compensation (default 50 %RH / 25 °C), waits 30 ms; call once per second.
print(sensor.read_raw())                                                 # Raw signal, (humidity_rh=None, temperature_c=None) → int ticks
# One SRAW_VOC measurement; the Gas Index Algorithm is not advanced.
print(sensor.read_raw(45.0, 22.5))                                       # Raw signal with live compensation, (humidity_rh, temperature_c) → int ticks
# Humidity and temperature are converted to ticks with CRC; give both or neither.
print(sensor.read_voc_index())                                           # VOC Index, (humidity_rh=None, temperature_c=None) → int
# One raw measurement followed by the Gas Index Algorithm; 0 during the initial blackout.
sensor.set_compensation(45.0, 22.5)                                      # Store compensation, (humidity_rh, temperature_c) → None
# Used by later read / read_raw / read_voc_index calls; (None, None) restores the defaults.
sensor.set_compensation(None, None)                                      # Default compensation, (humidity_rh, temperature_c) → None
sensor.reset_algorithm()                                                 # Reset the algorithm, () → None
# Drops the learned baseline; the 45 s blackout restarts.
sensor.heater_off()                                                      # Heater off, () → None
# Command 0x3615; the next measurement restarts the hotplate (allow warm-up).
print(hex(sensor.read_word(0x3682)))                                     # Raw read, (command) → int
# Writes the command, waits 30 ms, reads one CRC-checked word.
sensor.write_command(0x260F, bytes([0x80, 0x00, 0x66, 0x66]))            # Raw write, (command, data) → None
# The driver appends a CRC to every parameter word.
# sensor.soft_reset(I2CConnection(0x00))                                 # General-call soft reset, (general_call) → None
# Resets every general-call device on the bus and clears the algorithm; dedicated buses only.
