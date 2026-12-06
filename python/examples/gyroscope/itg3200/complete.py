"""Complete example for the ITG3200 — exercise every method in the public API.

Constructs the Full driver, reads rates, raw counts and the temperature, changes
the sample rate, low-pass filter and clock source, puts an axis in standby,
sleeps and wakes, calibrates the zero-rate offset, reads WHO_AM_I, configures
the INT pin and subscribes to data-ready events. The defaults are restored at
the end.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.gyroscope.itg3200 import ITG3200Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
gyro = ITG3200Full(connection)                           # Create ITG3200 Full driver, (connection)
                                                         # writes the Minimal defaults

print('WHO_AM_I 0x{:02X}'.format(gyro.who_am_i()))      # Read WHO_AM_I, () → int
                                                         # 0x68 at AD0 = 0

x, y, z = gyro.read_gyro()                               # Read angular rates, () → (x, y, z) °/s
                                                         # 14.375 LSB per °/s, minus the offset
print('rates', x, y, z)
print('raw', gyro.read_raw())                            # Read raw counts, () → (x, y, z) int
print('temperature {:.1f} °C'.format(gyro.read_temperature()))  # Read temperature, () → float °C
                                                         # 35 + (raw + 13200) / 280
t, rates = gyro.read_all()                               # Read all, () → (°C, (x, y, z))
                                                         # one 8-byte burst from TEMP_OUT_H

gyro.set_sample_rate(100)                                # Set sample rate, (hz) → None
                                                         # SMPLRT_DIV; ValueError if unreachable
print('rate', gyro.get_sample_rate())                    # Read sample rate, () → float Hz
gyro.set_dlpf(42)                                        # Set low-pass bandwidth, (bandwidth_hz) → None
                                                         # 256/188/98/42/20/10/5 Hz, keeps the output rate
gyro.set_clock_source(1)                                 # Set clock source, (source) → None
                                                         # 0 internal, 1-3 PLL X/Y/Z gyro, 4/5 external

gyro.set_standby(False, False, True)                     # Set axis standby, (x, y, z) → None
                                                         # Z gyro in standby
gyro.set_standby(False, False, False)                    # Set axis standby, (x, y, z) → None
gyro.sleep()                                             # Enter sleep mode, () → None
gyro.wake()                                              # Leave sleep mode, () → None
time.sleep(0.05)

print('offset', gyro.calibrate(100))                     # Calibrate, (samples=100) → (x, y, z) °/s
                                                         # keep the sensor still; averages the rate
gyro.set_offset(0.0, 0.0, 0.0)                           # Set offset, (x, y, z) → None
print('offset', gyro.get_offset())                       # Read offset, () → (x, y, z) °/s

gyro.configure_interrupt(False, False, True, True)       # Configure INT pin, (active_low, open_drain, latch, any_read_clear) → None
                                                         # push-pull, active high, latched, any read clears
gyro.enable_interrupt(ITG3200Full.SOURCE_DATA_READY)     # Enable source, (source) → None
print('status', gyro.poll_interrupt())                   # Read INT_STATUS, () → int
                                                         # SOURCE_* mask; clears the flags
gyro.disable_interrupt(ITG3200Full.SOURCE_DATA_READY)    # Disable source, (source) → None


def on_data(status):
    print('data ready, status', status)


gyro.on_interrupt(on_data)                               # Subscribe, (callback, int_pin=None) → None
                                                         # callback(status); polls without an INT pin
time.sleep(1)
gyro.off_interrupt()                                     # Unsubscribe, () → None

gyro.reset()                                             # Reset, () → None
                                                         # H_RESET, waits 50 ms, re-applies the defaults
