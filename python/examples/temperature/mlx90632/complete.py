"""Complete example for the MLX90632 — exercise every method in the public API.

Constructs the Full driver, reads the IDs, temperatures, raw RAM words and
status, changes the emissivity, runs a step-mode measurement, reads the
refresh rate and raw registers and finally resets the chip. The EEPROM
refresh-rate write and the extended-range switch are shown but disabled
(they alter the EEPROM / the measurement table).
"""

from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.mlx90632 import MLX90632Full, I2C_ADDRESS

WRITE_EEPROM = False      # set True to rewrite the refresh rate (limited EEPROM write cycles)
EXTENDED_RANGE = False    # set True on a medical-version part to try the extended range

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS, reg_bytes=2)  # Create I²C connection, (bus, addr=0x3A, reg_bytes=2) → Connection
sensor = MLX90632Full(connection)                        # Create MLX90632 Full driver, (connection) → reads calibration
                                                         # waits for eeprom_busy = 0, sets brown_out

print('product code 0x{:04X}'.format(sensor.product_code()))  # Read product code, () → int
                                                         # EE_PRODUCT_CODE 0x2409: version and FOV
print('chip ID {:04X} {:04X} {:04X}'.format(*sensor.chip_id()))  # Read chip ID, () → (id0, id1, id2)
                                                         # 0x2405–0x2407

obj, amb = sensor.read()                                 # Read temperatures, () → (object_c, ambient_c) °C
                                                         # waits for new_data, clears it afterwards
print('object {:.2f} °C  ambient {:.2f} °C'.format(obj, amb))
print('object {:.2f} °C'.format(sensor.read_object()))    # Read object temperature, () → float °C
                                                         # still reads the full RAM set
print('ambient {:.2f} °C'.format(sensor.read_ambient()))  # Read ambient temperature, () → float °C
                                                         # sensor package temperature
print('raw', sensor.read_raw())                          # Read raw RAM words, () → list[int]
                                                         # RAM_4–RAM_9 (RAM_52–RAM_60 in extended range)
print('new data', sensor.new_data())                     # Read new_data flag, () → bool
                                                         # REG_STATUS bit 0
sensor.clear_new_data()                                  # Clear new_data, () → None
                                                         # read-modify-write of REG_STATUS
print('cycle position', sensor.cycle_position())         # Read cycle position, () → int
                                                         # REG_STATUS[6:2], 1 or 2

sensor.set_emissivity(0.95)                              # Set emissivity, (epsilon) → None
                                                         # 0.1–1.0, driver-side only
print('emissivity', sensor.get_emissivity())             # Read emissivity, () → float
print('object at 0.95 {:.2f} °C'.format(sensor.read_object()))  # Read object temperature, () → float °C
sensor.set_emissivity(1.0)                               # Set emissivity, (epsilon) → None

sensor.set_mode('step')                                  # Set mode, (mode) → None
                                                         # 'halt', 'sleep_step', 'step', 'continuous'
obj, amb = sensor.measure_once()                         # Step measurement, () → (object_c, ambient_c) °C
                                                         # two soc triggers so both table halves are fresh
print('step: object {:.2f} °C  ambient {:.2f} °C'.format(obj, amb))
sensor.set_mode('continuous')                            # Set mode, (mode) → None

print('refresh rate {} Hz'.format(sensor.get_refresh_rate()))  # Read refresh rate, () → float Hz
                                                         # EE_MEAS_1 bits 10:8
if WRITE_EEPROM:
    sensor.set_refresh_rate(2, allow_eeprom_write=True)  # Write refresh rate, (hertz, allow_eeprom_write) → None
                                                         # 0.5–64 Hz, EEPROM erase + write in halt mode
if EXTENDED_RANGE:
    sensor.set_measurement_type(True)                    # Select measurement type, (extended) → None
                                                         # reset, halt, meas_select 0x11, mode restored
    print('extended', sensor.read())                     # Read temperatures, () → (object_c, ambient_c) °C
    sensor.set_measurement_type(False)                   # Select measurement type, (extended) → None

control = sensor.read_register(0x3001)                   # Read register, (address) → int
                                                         # raw 16-bit word, here REG_CONTROL
print('REG_CONTROL 0x{:04X}'.format(control))
sensor.write_register(0x3001, control)                   # Write register, (address, value) → None
                                                         # EEPROM region 0x2400–0x24FF refused

sensor.soft_reset()                                      # Soft reset, () → None
                                                         # 0x3005 ← 0x0006, then re-initialise
print('after reset {:.2f} °C'.format(sensor.read_object()))  # Read object temperature, () → float °C
