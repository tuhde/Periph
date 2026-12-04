"""Demo for the MLX90640 — thermal camera.

Sets 4 Hz per subpage and prints a complete frame once per second for 20 s
as an ASCII image (eight temperature bands) with the minimum, maximum,
hotspot position and ambient temperature. Reports the failed pixels, shows
the effect of emissivity 0.95, reads the centre pixel, switches to 16-bit
resolution and to subpage 0 only, then restores the defaults. Programming
a new I²C address is documented but skipped (it writes the EEPROM).
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.temperature.mlx90640 import MLX90640Full, I2C_ADDRESS

BANDS = ' .:-=+*#'

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS, reg_bytes=2)  # Create I²C connection, (bus, addr=0x33, reg_bytes=2) → Connection
sensor = MLX90640Full(connection)                        # Create MLX90640 Full driver, (connection) → reads the EEPROM


def show(frame):
    """Print the frame as ASCII art plus min/max/hotspot."""
    valid = [t for t in frame if t == t]
    lo, hi = min(valid), max(valid)
    span = (hi - lo) or 1.0
    for row in range(24):
        line = ''
        for col in range(32):
            t = frame[row * 32 + col]
            line += '?' if t != t else BANDS[min(7, int((t - lo) / span * 8))]
        print(line)
    hot = frame.index(hi)
    print('min {:.1f} °C  max {:.1f} °C  hotspot row {} column {}'.format(lo, hi, hot // 32, hot % 32))


# --- Camera setup: 4 Hz per subpage, defaults otherwise ---
sensor.set_refresh_rate(4)                               # Set refresh rate, (hertz) → None
print('refresh {} Hz, {} bit'.format(sensor.get_refresh_rate(), sensor.get_resolution()))  # Read refresh rate, () → float Hz; Read ADC resolution, () → int bits
print('failed/outlier pixels:', sensor.bad_pixels())     # List bad pixels, () → list[int]
sensor.correct_bad_pixels(True)                          # Enable bad-pixel correction, (on) → None

# --- Thermal camera: one frame per second for 20 s ---
for _ in range(20):
    start = time.ticks_ms()
    show(sensor.read_frame())                            # Read frame, () → list[float] 768 °C
    print('ambient {:.1f} °C'.format(sensor.read_ambient()))  # Read ambient, () → float °C
    time.sleep_ms(max(0, 1000 - time.ticks_diff(time.ticks_ms(), start)))

# --- Emissivity: 1.0 → 0.95 raises the computed temperatures ---
centre = sensor.read_pixel(12, 16)                       # Read pixel, (row, column) → float °C
sensor.set_emissivity(0.95)                              # Set emissivity, (epsilon) → None
sensor.set_reflected_temperature(None)                   # Set reflected temperature, (celsius) → None (Ta − 8 °C)
sensor.read_frame()                                      # Read frame, () → list[float] 768 °C
print('centre: ε=1.0 {:.2f} °C, ε={} {:.2f} °C'.format(
    centre, sensor.get_emissivity(), sensor.read_pixel(12, 16)))  # Read emissivity, () → float; Read pixel, (row, column) → float °C
sensor.set_emissivity(1.0)                               # Set emissivity, (epsilon) → None

# --- 16-bit resolution and subpage 0 only ---
sensor.set_resolution(16)                                # Set ADC resolution, (bits) → None
sensor.set_subpage_mode('subpage0')                      # Set subpage mode, (mode) → None
sensor.clear_data_ready()                                # Clear new_data, () → None
while not sensor.data_ready():                           # Read new_data, () → bool
    time.sleep_ms(10)
subpage, values = sensor.read_subpage()                  # Read subpage, () → (int, list[float])
print('subpage {} at 16 bit: centre {:.1f} °C'.format(subpage, values[12 * 32 + 16]))
raw = sensor.read_raw()                                  # Read raw RAM, () → list[int] 832 words
print('raw Ta_PTAT', raw[800], 'VDDpix', raw[810])

# --- Step mode trigger and raw register access ---
sensor.step_measurement()                                # Start step measurement, () → None
print('status 0x{:04X}'.format(sensor.read_register(0x8000)))  # Read register, (address) → int

# --- Restore the defaults: chess pattern, alternating subpages, 18 bit, 2 Hz ---
sensor.set_chess_mode(True)                              # Set reading pattern, (chess) → None
sensor.set_subpage_mode('alternate')                     # Set subpage mode, (mode) → None
sensor.set_resolution(18)                                # Set ADC resolution, (bits) → None
sensor.write_register(0x800D, (sensor.read_register(0x800D) & ~0x0380) | (2 << 7))  # Write register, (address, value) → None
print('restored: {} Hz'.format(sensor.get_refresh_rate()))  # Read refresh rate, () → float Hz

# --- Skipped: writes the EEPROM (about 10 write cycles) ---
# sensor.set_i2c_address(0x34, allow_eeprom_write=True)  # Program I²C address, (address, allow_eeprom_write) → None
