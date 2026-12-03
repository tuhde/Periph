"""Demo for the MLX90614 — non-contact thermometer.

Prints the device ID and flags, then reads the object and ambient
temperature once per second for 30 s (aim at a hot cup, a hand and a wall).
Writes the emissivity 1.0 → 0.95 and back, reading each value back from
EEPROM (the new emissivity only affects readings after a power cycle),
prints the filter configuration and finally puts the chip to sleep and
wakes it. GPIO 4 (open drain) is wired to SDA for wake().
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.temperature.mlx90614 import MLX90614Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
wake_pin = MicroPythonOutputPin(Pin(4, Pin.OPEN_DRAIN, value=1))
sensor = MLX90614Full(connection, I2C_ADDRESS, wake_pin)  # Create MLX90614 Full driver, (connection, address=0x5A, wake_pin=None)

# --- Identify the sensor ---
print('ID 0x{:016X}'.format(sensor.read_id()))           # Read device ID, () → int
print('flags 0x{:04X}'.format(sensor.read_flags()))      # Read flags, () → int
print('address 0x{:02X}'.format(sensor.get_address()))   # Read slave address, () → int
print('range {:.2f}..{:.2f} °C'.format(*sensor.get_range()))  # Read PWM range, () → (float, float) °C

# --- Thermometer: aim at a hot cup, a hand and a wall ---
for _ in range(30):
    obj = sensor.read_object_temperature()               # Read object temperature, () → float °C
    amb = sensor.read_ambient_temperature()              # Read ambient temperature, () → float °C
    print('obj {:.2f} °C / amb {:.2f} °C  raw IR1 {}'.format(obj, amb, sensor.read_raw_ir(1)))  # Read raw IR, (channel) → int
    time.sleep(1)
try:
    print('object 2 {:.2f} °C'.format(sensor.read_object2_temperature()))  # Read object 2 temperature, () → float °C
except OSError:
    print('single-zone part: no object 2')
print('TA word 0x{:04X}'.format(sensor.read_ram(0x06)))  # Read RAM word, (address) → int

# --- Emissivity 1.0 → 0.95 and back (effective after a power cycle) ---
original = sensor.get_emissivity()                       # Read emissivity, () → float
print('emissivity {:.3f}'.format(original))
sensor.set_emissivity(0.95)                              # Write emissivity, (epsilon) → None
print('emissivity now {:.3f} (EEPROM 0x{:04X})'.format(sensor.get_emissivity(), sensor.read_eeprom(0x04)))  # Read EEPROM word, (address) → int
sensor.set_emissivity(original)                          # Write emissivity, (epsilon) → None
print('emissivity restored {:.3f}'.format(sensor.get_emissivity()))

# --- Filter configuration (rewritten with the current values) ---
config = sensor.get_config()                             # Read CONFIG1, () → int
fir_code = (config >> 8) & 7
print('CONFIG1 0x{:04X}: IIR code {}, FIR code {}, gain code {}'.format(config, config & 7, fir_code, (config >> 11) & 7))
sensor.set_filters(128 << (fir_code - 4) if fir_code >= 4 else 1024, config & 7)  # Set filters, (fir, iir) → None
sensor.set_gain((config >> 11) & 7)                      # Set gain, (code) → None

# --- Sleep and wake ---
sensor.sleep()                                           # Enter sleep, () → None
print('sleeping ...')
time.sleep(3)
sensor.wake()                                            # Wake, () → None
print('awake: obj {:.2f} °C'.format(sensor.read_object_temperature()))  # Read object temperature, () → float °C
