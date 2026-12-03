"""Complete example for the MLX90614 — exercise every method in the public API.

Constructs the Full driver, reads the temperatures, raw IR data, RAM and
EEPROM words, flags and the device ID, rewrites the EEPROM settings with
their current values (emissivity, filters, gain, address, range), then puts
the chip to sleep and wakes it. GPIO 4 (open drain) is wired to SDA for
wake(). The MLX90614 is an SMBus part: keep the bus clock at 100 kHz or less.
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
                                                         # no bus access; wake_pin is wired to SDA

print('object {:.2f} °C'.format(sensor.read_object_temperature()))    # Read object temperature, () → float °C
                                                         # TOBJ1, 0.02 K per LSB, PEC verified
print('ambient {:.2f} °C'.format(sensor.read_ambient_temperature()))  # Read ambient temperature, () → float °C
                                                         # TA, die temperature
try:
    print('object 2 {:.2f} °C'.format(sensor.read_object2_temperature()))  # Read object 2 temperature, () → float °C
                                                         # dual-zone parts only
except OSError as e:
    print('object 2:', e)                                # single-zone part
print('raw IR1', sensor.read_raw_ir(1))                  # Read raw IR, (channel) → int
                                                         # sign-magnitude decoded
print('RAM 0x06 0x{:04X}'.format(sensor.read_ram(0x06)))     # Read RAM word, (address) → int
                                                         # 0x00–0x1F, here TA
print('EEPROM 0x05 0x{:04X}'.format(sensor.read_eeprom(0x05)))  # Read EEPROM word, (address) → int
                                                         # 0x00–0x1F, here CONFIG1

eps = sensor.get_emissivity()                            # Read emissivity, () → float
                                                         # EEPROM 0x04 / 65535
sensor.set_emissivity(eps)                               # Write emissivity, (epsilon) → None
                                                         # 0.1–1.0, erase + write + verify, effective after power cycle
config = sensor.get_config()                             # Read CONFIG1, () → int
print('config 0x{:04X}'.format(config))
fir = 128 << (((config >> 8) & 7) - 4) if (config >> 8) & 7 >= 4 else 1024
sensor.set_filters(fir, config & 7)                      # Set filters, (fir, iir) → None
                                                         # FIR 128–1024, IIR code 0–7; bits 10:8, 2:0 only
sensor.set_gain((config >> 11) & 7)                      # Set gain, (code) → None
                                                         # code 0–7; bits 13:11 only
address = sensor.get_address()                           # Read slave address, () → int
                                                         # EEPROM 0x0E bits 6:0
sensor.set_address(address)                              # Write slave address, (address) → None
                                                         # effective after power cycle
to_min, to_max = sensor.get_range()                      # Read PWM range, () → (float, float) °C
print('range {:.2f}..{:.2f} °C'.format(to_min, to_max))
sensor.set_range(to_min, to_max)                         # Write PWM range, (to_min_c, to_max_c) → None
                                                         # TOMIN/TOMAX = 100 × (T + 273.15)
sensor.write_eeprom(0x04, sensor.read_eeprom(0x04))      # Write EEPROM word, (address, value) → None
                                                         # refuses 0x0F, 0x19 and the ID cells

print('flags 0x{:04X}'.format(sensor.read_flags()))      # Read flags, () → int
                                                         # EEBUSY bit 7, EE_DEAD bit 5, INIT bit 4
print('ID 0x{:016X}'.format(sensor.read_id()))           # Read device ID, () → int
                                                         # 64 bits from EEPROM 0x1C–0x1F

sensor.sleep()                                           # Enter sleep, () → None
                                                         # command 0xFF + PEC, about 2.5 µA
time.sleep(1)
sensor.wake()                                            # Wake, () → None
                                                         # SDA low 40 ms via wake_pin, then 250 ms until valid
print('object {:.2f} °C'.format(sensor.read_object_temperature()))    # Read object temperature, () → float °C
