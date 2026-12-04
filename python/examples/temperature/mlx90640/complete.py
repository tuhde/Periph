"""Complete example for the MLX90640 — exercise every method in the public API.

Constructs the Full driver, reads frames, subpages, single pixels, the
ambient temperature and the raw RAM block, changes the refresh rate,
resolution, reading pattern and subpage mode, the emissivity and the
reflected temperature, lists and corrects bad pixels, triggers a step
measurement and accesses raw registers. The EEPROM address write is shown
but disabled (the EEPROM allows only about 10 write cycles).
"""

from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.mlx90640 import MLX90640Full, I2C_ADDRESS

WRITE_EEPROM = False      # set True to program a new I²C address (limited EEPROM write cycles)

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS, reg_bytes=2)  # Create I²C connection, (bus, addr=0x33, reg_bytes=2) → Connection
sensor = MLX90640Full(connection)                        # Create MLX90640 Full driver, (connection) → reads the EEPROM
                                                         # waits 80 ms + one refresh period, 832 EEPROM words

frame = sensor.read_frame()                              # Read frame, () → list[float] 768 °C
                                                         # two subpages, NaN for failed pixels
valid = [t for t in frame if t == t]
print('frame min {:.1f} max {:.1f} °C'.format(min(valid), max(valid)))
print('ambient {:.2f} °C'.format(sensor.read_ambient()))  # Read ambient, () → float °C
                                                         # Ta from a new subpage
subpage, values = sensor.read_subpage()                  # Read subpage, () → (int, list[float])
                                                         # only that subpage's chess pixels are valid
print('subpage', subpage, 'pixel (0,0) {:.1f} °C'.format(values[0]))
print('pixel (12,16) {:.1f} °C'.format(sensor.read_pixel(12, 16)))  # Read pixel, (row, column) → float °C
                                                         # from the latest frame
raw = sensor.read_raw()                                  # Read raw RAM, () → list[int] 832 words
                                                         # 0x0400–0x073F, signed
print('raw VDDpix', raw[810], 'PTAT', raw[800])
print('data ready', sensor.data_ready())                 # Read new_data, () → bool
                                                         # status register bit 3
sensor.clear_data_ready()                                # Clear new_data, () → None

sensor.set_refresh_rate(4)                               # Set refresh rate, (hertz) → None
                                                         # 0.5–64 Hz per subpage
print('refresh rate {} Hz'.format(sensor.get_refresh_rate()))  # Read refresh rate, () → float Hz
sensor.set_resolution(19)                                # Set ADC resolution, (bits) → None
                                                         # 16–19, corrected in the calculation
print('resolution {} bit'.format(sensor.get_resolution()))  # Read ADC resolution, () → int bits
sensor.set_resolution(18)                                # Set ADC resolution, (bits) → None
sensor.set_chess_mode(False)                             # Set reading pattern, (chess) → None
                                                         # interleaved: offset correction, lower accuracy
sensor.set_chess_mode(True)                              # Set reading pattern, (chess) → None
sensor.set_subpage_mode('subpage0')                      # Set subpage mode, (mode) → None
                                                         # 'alternate', 'subpage0', 'subpage1'
sensor.set_subpage_mode('alternate')                     # Set subpage mode, (mode) → None

sensor.set_emissivity(0.95)                              # Set emissivity, (epsilon) → None
                                                         # 0.1–1.0, driver-side only
print('emissivity', sensor.get_emissivity())             # Read emissivity, () → float
sensor.set_reflected_temperature(20.0)                   # Set reflected temperature, (celsius) → None
                                                         # None = Ta − 8 °C
sensor.set_reflected_temperature(None)                   # Set reflected temperature, (celsius) → None
sensor.set_emissivity(1.0)                               # Set emissivity, (epsilon) → None

print('bad pixels', sensor.bad_pixels())                 # List bad pixels, () → list[int]
                                                         # frame indices: failed (0x0000) or outlier
sensor.correct_bad_pixels(True)                          # Enable bad-pixel correction, (on) → None
                                                         # mean of the valid neighbours in read_frame
sensor.read_frame()                                      # Read frame, () → list[float] 768 °C
sensor.correct_bad_pixels(False)                         # Enable bad-pixel correction, (on) → None

sensor.step_measurement()                                # Start step measurement, () → None
                                                         # sets start_of_measurement in 0x8000

control = sensor.read_register(0x800D)                   # Read register, (address) → int
                                                         # raw 16-bit word, here control register 1
print('control register 1 0x{:04X}'.format(control))
sensor.write_register(0x800D, control)                   # Write register, (address, value) → None
                                                         # EEPROM region 0x2400–0x273F refused
if WRITE_EEPROM:
    sensor.set_i2c_address(0x34, allow_eeprom_write=True)  # Program I²C address, (address, allow_eeprom_write) → None
                                                         # erase + write 0x240F, active after power cycle
