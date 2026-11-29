"""Demo for the TSL2591 — a wide-range light meter.

Prints the ID, reads raw counts and lux once a second for 15 s at medium
gain, auto-gains while you cover and uncover the sensor, compares the lux
estimate across all gains and three integration times, sets a threshold
window with persistence 3 and reports the lux whenever it is left, shows the
no-persist interrupt, forced interrupts, sleep-after-interrupt, power
control and reset.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.light.tsl2591 import (TSL2591Full, I2C_ADDRESS, GAIN_LOW, GAIN_MEDIUM,
                                        GAIN_HIGH, GAIN_MAX, ATIME_100MS, ATIME_200MS,
                                        ATIME_400MS, SOURCE_ALS, SOURCE_NO_PERSIST)

GAIN_NAMES = {GAIN_LOW: 'low', GAIN_MEDIUM: 'medium', GAIN_HIGH: 'high', GAIN_MAX: 'max'}

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = TSL2591Full(connection)                         # Create TSL2591 Full driver, (connection)

print('ID 0x{:02X}'.format(sensor.device_id()))          # Read the ID register, () → int

# --- Light meter at the default medium gain ---
# Medium gain and 100 ms suit indoor light; both channels are read in one
# block so the pair always belongs to the same integration.
for _ in range(15):
    ch0, ch1 = sensor.read_raw()                         # Read both channels, () → (int, int)
    lux = sensor.read()                                  # Read illuminance, () → float lux
    print('ch0 {:5d}  ch1 {:5d}  {:9.2f} lx'.format(ch0, ch1, lux))
    time.sleep(1)

# --- Auto-gain: cover and uncover the sensor ---
# The gain steps up in darkness and down in bright light until channel 0
# lies between 100 and 30 000 counts.
for _ in range(10):
    gain = sensor.auto_gain()                            # Auto-gain, (min_count=100, max_count=30000) → int
    print('gain {:6s}  {:.1f} s  {:9.2f} lx'.format(
        GAIN_NAMES[gain], sensor.integration_time(), sensor.read_lux()))  # Integration time, () → float s
    time.sleep(1)

# --- Compare the lux estimate across settings on a constant light ---
# Every gain/integration pair should give about the same lux; saturated
# settings are reported instead of a meaningless value.
for atime in (ATIME_100MS, ATIME_200MS, ATIME_400MS):
    sensor.set_integration_time(atime)                   # Set integration time, (atime 0–5) → None
    for gain in (GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH, GAIN_MAX):
        sensor.set_gain(gain)                            # Set ADC gain, (gain) → None
        ch0, ch1 = sensor.read_raw()                     # Read both channels, () → (int, int)
        try:
            lux = sensor.read_lux()                      # Read illuminance, () → float lux
            print('{:4d} ms  {:6s}  {:9.2f} lx  (formula {:9.2f})'.format(
                (sensor.get_integration_time() + 1) * 100, GAIN_NAMES[sensor.get_gain()], lux,
                sensor.lux_from_raw(ch0, ch1, gain, atime)))  # Lux from counts, (ch0, ch1, gain, atime) → float lux
        except ValueError:
            print('{:4d} ms  {:6s}  saturated'.format((atime + 1) * 100, GAIN_NAMES[gain]))
sensor.set_integration_time(ATIME_100MS)
sensor.set_gain(GAIN_MEDIUM)

# --- Alarm: report the lux whenever the window is left ---
# A window of ±50 % around the current channel-0 count with persistence 3
# ignores short flickers; cover the sensor to trigger it.
ch0, _ = sensor.read_raw()
sensor.set_thresholds(ch0 // 2, min(65535, ch0 * 3 // 2))  # Set persist window, (low, high, no_persist=False) → None
sensor.set_persistence(3)                                # Persist filter, (cycles 0–60) → None
sensor.clear_interrupt(both=True)                        # Clear interrupts, (no_persist=False, both=False) → None
sensor.enable_interrupt(SOURCE_ALS)                      # Enable interrupt source, (source) → None
sensor.on_interrupt(lambda s: print('left window: {:.2f} lx'.format(sensor.read_lux())))  # Subscribe, (callback(status), int_pin=None) → None
print('cover the sensor now')
time.sleep(10)
sensor.off_interrupt()                                   # Unsubscribe, () → None
for _ in range(5):
    print('pending:', hex(sensor.poll_interrupt()))      # Pending sources, () → int
    time.sleep(1)
sensor.disable_interrupt(SOURCE_ALS)                     # Disable interrupt source, (source) → None

# --- No-persist interrupt ---
# The no-persist window fires after a single integration outside it.
sensor.set_thresholds(ch0 // 2, min(65535, ch0 * 3 // 2), no_persist=True)  # Set no-persist window, (low, high, no_persist=True) → None
sensor.enable_interrupt(SOURCE_NO_PERSIST)               # Enable interrupt source, (source) → None
print('cover the sensor briefly')
for _ in range(5):
    print('no-persist pending:', sensor.status()['npintr'])  # Decoded status, () → dict
    time.sleep(1)
sensor.clear_interrupt(no_persist=True)                  # Clear interrupts, (no_persist=False, both=False) → None
sensor.disable_interrupt(SOURCE_NO_PERSIST)              # Disable interrupt source, (source) → None

# --- Forced interrupt and sleep-after-interrupt ---
# 0xE4 sets both interrupt flags by software; with SAI set the chip powers
# down after an interrupt cycle until the interrupt is cleared.
sensor.force_interrupt()                                 # Force an interrupt, () → None
print('forced:', sensor.status())                        # Decoded status, () → dict
sensor.clear_interrupt(both=True)                        # Clear interrupts, (no_persist=False, both=False) → None
sensor.set_sleep_after_interrupt(True)                   # Sleep after interrupt, (enabled) → None
sensor.set_sleep_after_interrupt(False)                  # Sleep after interrupt, (enabled) → None

# --- Power control and reset ---
# disable() powers the chip down; enable() restarts conversion and the first
# reading waits one integration. reset() restores the Minimal defaults.
sensor.disable()                                         # Power down, () → None
print('valid after disable:', sensor.data_valid())       # Integration complete, () → bool
sensor.enable()                                          # Power up, () → None
print('{:.2f} lx'.format(sensor.read()))                 # Read illuminance, () → float lux
sensor.reset()                                           # Reset the chip, () → None
print('after reset: gain', GAIN_NAMES[sensor.get_gain()], 'atime', sensor.get_integration_time())  # Current settings, () → int
