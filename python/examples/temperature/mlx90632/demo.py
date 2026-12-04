"""Demo for the MLX90632 — contactless thermometer.

Prints the product code and chip ID, then reads the object and ambient
temperature once per second for 20 s (aim at a hand, a forehead, a cup).
Changes the emissivity to 0.95 and shows the effect, takes one step-mode
measurement, prints the raw RAM words and the cycle position and finally
resets the chip. Switching to the extended range and writing the refresh
rate are documented but skipped (they alter the EEPROM / measurement table).
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.mlx90632 import MLX90632Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS, reg_bytes=2)  # Create I²C connection, (bus, addr=0x3A, reg_bytes=2) → Connection
sensor = MLX90632Full(connection)                        # Create MLX90632 Full driver, (connection) → reads calibration

# --- Identify the sensor ---
print('product code 0x{:04X}'.format(sensor.product_code()))  # Read product code, () → int
print('chip ID {:04X} {:04X} {:04X}'.format(*sensor.chip_id()))  # Read chip ID, () → (id0, id1, id2)
print('refresh rate {} Hz'.format(sensor.get_refresh_rate()))  # Read refresh rate, () → float Hz

# --- Thermometer: 20 s, one reading per second ---
for _ in range(20):
    obj, amb = sensor.read()                             # Read temperatures, () → (object_c, ambient_c) °C
    print('object {:.2f} °C  ambient {:.2f} °C'.format(obj, amb))
    time.sleep(1)

# --- Emissivity: 1.0 → 0.95 raises the computed object temperature ---
before = sensor.read_object()                            # Read object temperature, () → float °C
sensor.set_emissivity(0.95)                              # Set emissivity, (epsilon) → None
print('emissivity {}: {:.2f} °C → {:.2f} °C'.format(sensor.get_emissivity(), before, sensor.read_object()))  # Read emissivity, () → float; Read object temperature, () → float °C
sensor.set_emissivity(1.0)                               # Set emissivity, (epsilon) → None

# --- Step mode: one measurement on demand ---
sensor.set_mode('step')                                  # Set mode, (mode) → None
obj, amb = sensor.measure_once()                         # Step measurement, () → (object_c, ambient_c) °C
print('step: object {:.2f} °C  ambient {:.2f} °C'.format(obj, amb))
sensor.set_mode('continuous')                            # Set mode, (mode) → None

# --- Raw data ---
print('ambient only {:.2f} °C'.format(sensor.read_ambient()))  # Read ambient temperature, () → float °C
print('new data', sensor.new_data())                     # Read new_data flag, () → bool
sensor.clear_new_data()                                  # Clear new_data, () → None
print('raw', sensor.read_raw(), 'cycle position', sensor.cycle_position())  # Read raw RAM words, () → list[int]; Read cycle position, () → int
print('REG_STATUS 0x{:04X}'.format(sensor.read_register(0x3FFF)))  # Read register, (address) → int
sensor.write_register(0x3FFF, sensor.read_register(0x3FFF) & ~1)  # Write register, (address, value) → None

# --- Skipped: they alter the EEPROM / the measurement table ---
# sensor.set_measurement_type(True)                      # Select measurement type, (extended) → None (medical version only)
# sensor.set_refresh_rate(4, allow_eeprom_write=True)    # Write refresh rate, (hertz, allow_eeprom_write) → None

sensor.soft_reset()                                      # Soft reset, () → None
print('after reset: object {:.2f} °C'.format(sensor.read_object()))  # Read object temperature, () → float °C
