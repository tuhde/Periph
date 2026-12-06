"""Demo for the ITG3200 — turn-rate and heading integrator.

Prints WHO_AM_I, calibrates the zero-rate offset with the board at rest, then
integrates the Z rate at 100 Hz for 10 s and prints the heading change in
degrees while the board is rotated by hand. Shows the effect of three low-pass
settings (256, 42 and 5 Hz) on the noise (standard deviation at rest), prints
the temperature, switches to data-ready interrupt reads, then sleeps/wakes and
puts one axis in standby.
"""

import math
import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.gyroscope.itg3200 import ITG3200Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
gyro = ITG3200Full(connection)                           # Create ITG3200 Full driver, (connection)

print('WHO_AM_I 0x{:02X}'.format(gyro.who_am_i()))      # Read WHO_AM_I, () → int
print('Keep the board still: calibrating...')
time.sleep(0.5)
print('offset', gyro.calibrate(100))                     # Calibrate, (samples=100) → (x, y, z) °/s

gyro.set_sample_rate(100)                                # Set sample rate, (hz) → None
heading = 0.0
print('Rotate the board about Z for 10 s')
for _ in range(1000):
    heading += gyro.read_gyro()[2] * 0.01                # Read angular rates, () → (x, y, z) °/s
    time.sleep(0.01)
print('heading change {:.1f} °'.format(heading))

for bandwidth in (256, 42, 5):
    gyro.set_dlpf(bandwidth)                             # Set low-pass bandwidth, (bandwidth_hz) → None
    time.sleep(0.05)
    samples = [gyro.read_gyro()[2] for _ in range(100)]
    mean = sum(samples) / len(samples)
    sigma = math.sqrt(sum((s - mean) ** 2 for s in samples) / len(samples))
    print('{} Hz low-pass: noise {:.3f} °/s'.format(bandwidth, sigma))

print('temperature {:.1f} °C'.format(gyro.read_temperature()))  # Read temperature, () → float °C

count = [0]


def on_data(status):
    count[0] += 1


gyro.on_interrupt(on_data)                               # Subscribe, (callback, int_pin=None) → None
time.sleep(1)
gyro.off_interrupt()                                     # Unsubscribe, () → None
print('data-ready events in 1 s:', count[0])

gyro.sleep()                                             # Enter sleep mode, () → None
time.sleep(0.5)
gyro.wake()                                              # Leave sleep mode, () → None
gyro.set_standby(True, False, False)                     # Set axis standby, (x, y, z) → None
time.sleep(0.5)
gyro.set_standby(False, False, False)
print('raw', gyro.read_raw())                            # Read raw counts, () → (x, y, z)
print('all', gyro.read_all())                            # Read all, () → (°C, (x, y, z))
gyro.reset()                                             # Reset, () → None
