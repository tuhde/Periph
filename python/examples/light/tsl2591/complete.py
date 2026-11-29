"""Complete example for the TSL2591 — exercise every method in the public API.

Reads lux and the raw channel counts, changes gain and integration time,
auto-gains, computes lux from raw counts, reads the status, programs both
threshold windows, persistence and sleep-after-interrupt, uses the
special-function interrupt commands and interrupt delivery, then powers
down, up and resets the chip.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.light.tsl2591 import (TSL2591Full, I2C_ADDRESS, GAIN_LOW, GAIN_MEDIUM,
                                        GAIN_HIGH, ATIME_100MS, ATIME_300MS,
                                        SOURCE_ALS, SOURCE_NO_PERSIST)

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = TSL2591Full(connection)                         # Create TSL2591 Full driver, (connection)
                                                         # checks ID 0x50, medium gain, 100 ms, waits for AVALID

print(hex(sensor.device_id()))                           # Read the ID register, () → int
                                                         # 0x50 for the TSL2591 / TSL25911
print(sensor.read())                                     # Read illuminance, () → float lux
                                                         # raises ValueError on a saturated channel
print(sensor.read_lux())                                 # Read illuminance, () → float lux
                                                         # same as read()
ch0, ch1 = sensor.read_raw()                             # Read both channels, () → (int ch0, int ch1)
                                                         # one block read: ch0 visible+IR, ch1 IR
print(ch0, ch1)
print(sensor.lux_from_raw(ch0, ch1, GAIN_MEDIUM, ATIME_100MS))  # Lux from counts, (ch0, ch1, gain, atime) → float lux
                                                         # pure computation of the ams formula, no bus access

sensor.set_gain(GAIN_HIGH)                               # Set ADC gain, (gain GAIN_LOW…GAIN_MAX) → None
                                                         # ≈ 428×; restarts the integration
print(sensor.get_gain())                                 # Current gain, () → int
                                                         # GAIN_LOW 0x00 … GAIN_MAX 0x30
sensor.set_integration_time(ATIME_300MS)                 # Set integration time, (atime 0–5) → None
                                                         # 300 ms; restarts the integration
print(sensor.get_integration_time())                     # Current integration setting, () → int
                                                         # ATIME_100MS 0 … ATIME_600MS 5
print(sensor.integration_time())                         # Integration time, () → float s
                                                         # (ATIME + 1) × 0.1
print(sensor.auto_gain())                                # Auto-gain, (min_count=100, max_count=30000) → int
                                                         # steps the gain until ch0 lies within the limits
sensor.set_integration_time(ATIME_100MS)

print(sensor.data_valid())                               # Integration complete, () → bool
                                                         # STATUS.AVALID
print(sensor.status())                                   # Decoded status, () → dict
                                                         # avalid, aint, npintr

sensor.set_thresholds(100, 20000)                        # Set persist window, (low, high counts 0–65535, no_persist=False) → None
                                                         # AILT/AIHT, compared with channel 0
sensor.set_thresholds(50, 30000, no_persist=True)        # Set no-persist window, (low, high, no_persist=True) → None
                                                         # NPAILT/NPAIHT, bypasses the persist filter
sensor.set_persistence(3)                                # Persist filter, (cycles 0–60) → None
                                                         # 3 consecutive out-of-range cycles raise AINT
sensor.set_sleep_after_interrupt(False)                  # Sleep after interrupt, (enabled) → None
                                                         # ENABLE.SAI: power down after an interrupt cycle
sensor.enable_interrupt(SOURCE_ALS)                      # Enable interrupt source, (source) → None
                                                         # ENABLE.AIEN drives INT on AINT
sensor.force_interrupt()                                 # Force an interrupt, () → None
                                                         # special function 0xE4 sets AINT and NPINTR
print(sensor.poll_interrupt())                           # Pending sources, () → int
                                                         # reads STATUS and clears what it reports
sensor.clear_interrupt(no_persist=False, both=True)      # Clear interrupts, (no_persist=False, both=False) → None
                                                         # 0xE6 ALS, 0xEA no-persist, 0xE7 both
sensor.on_interrupt(lambda s: print('interrupt', hex(s)))  # Subscribe, (callback(status), int_pin=None) → None
                                                         # falling edge on INT, or poll once per integration
time.sleep(10)
sensor.off_interrupt()                                   # Unsubscribe, () → None
sensor.disable_interrupt(SOURCE_ALS | SOURCE_NO_PERSIST)  # Disable interrupt sources, (source) → None
                                                         # clears ENABLE.AIEN / NPIEN

sensor.disable()                                         # Power down, () → None
                                                         # ENABLE.PON = AEN = 0
sensor.enable()                                          # Power up, () → None
                                                         # ENABLE.PON | AEN; first data after one integration
sensor.set_gain(GAIN_LOW)
sensor.reset()                                           # Reset the chip, () → None
                                                         # CONFIG.SRESET, then the Minimal defaults again
print(sensor.read())
