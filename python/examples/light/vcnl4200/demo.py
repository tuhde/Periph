"""Demo for the VCNL4200 — presence-activated display light.

Prints the device ID and settings, reads proximity and lux every 0.2 s for
10 s, calibrates the cancellation level with nothing in front of the sensor,
sets a close/away threshold window with persistence 2 and prints each
interrupt event for 15 s, steps through the four ALS integration times,
switches the PS between 12 and 16 bit and through the IRED currents, shows
active-force mode and the proximity logic output, then powers both sensors
down.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.light.vcnl4200 import (VCNL4200Full, I2C_ADDRESS, SOURCE_ALS_HIGH,
                                         SOURCE_ALS_LOW, SOURCE_PS_CLOSE, SOURCE_PS_AWAY,
                                         FLAG_SUNLIGHT_PROTECT, FLAG_PS_SATURATED,
                                         als_sensitivity, als_max_range)

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
sensor = VCNL4200Full(connection)                        # Create VCNL4200 Full driver, (connection)

print('ID 0x{:04X}'.format(sensor.device_id()))          # Read the ID register, () → int
print('ALS integration {} ms'.format(sensor.get_als_integration_time()))  # ALS integration time, () → int ms

# --- Live readings ---
# Move a hand towards the sensor: the proximity count rises as more IRED
# light is reflected; the lux value follows the room light.
for _ in range(50):
    print('proximity {:5d}  {:8.1f} lx  white {:5d}  als {:5d}'.format(
        sensor.read_proximity(),                         # Read proximity, () → int counts
        sensor.read_lux(),                               # Read ambient light, () → float lux
        sensor.read_white(),                             # Read raw white channel, () → int counts
        sensor.read_als()))                              # Read raw ALS, () → int counts
    time.sleep(0.2)

# --- Calibrate the cancellation ---
# With nothing in front of the sensor the count is cross talk from the
# cover glass; subtracting it makes "no target" read close to 0.
print('remove any object in front of the sensor')
time.sleep(3)
baseline = sum(sensor.read_proximity() for _ in range(8)) // 8
sensor.set_ps_cancellation(baseline)                     # Cancellation, (level 0–65535) → None
print('cancellation level', baseline)

# --- Close/away window with interrupts ---
# Above the high threshold the PS reports "close", below the low threshold
# "away"; persistence 2 ignores single noisy samples and smart persistence
# keeps the response fast.
sensor.set_ps_thresholds(300, 1000)                      # PS window, (low away, high close) → None
print('PS window', sensor.get_ps_thresholds())           # PS window, () → (low, high)
sensor.set_ps_persistence(2)                             # PS persistence, (count 1–4) → None
sensor.set_ps_smart_persistence(True)                    # Smart persistence, (on) → None
sensor.set_ps_sunlight(True, double_immunity=True)    # Sunlight, (cancel, double_immunity, capability_1_5x, output_ff) → None
lux_counts = sensor.read_als()
sensor.set_als_thresholds(lux_counts // 2, min(65535, lux_counts * 2))  # ALS window, (low, high) → None
print('ALS window', sensor.get_als_thresholds())         # ALS window, () → (low, high)
sensor.set_als_interrupt_channel(False)                  # ALS interrupt channel, (white) → None
sensor.set_als_persistence(4)                            # ALS persistence, (count 1/2/4/8) → None
sensor.status()                                          # Interrupt flags, () → int (clears stale flags)
sensor.enable_interrupt(SOURCE_PS_CLOSE | SOURCE_PS_AWAY | SOURCE_ALS_HIGH | SOURCE_ALS_LOW)  # Enable sources, (source) → None


def on_event(flags):
    if flags & SOURCE_PS_CLOSE:
        print('close: wake the display')
    if flags & SOURCE_PS_AWAY:
        print('away: dim the display')
    if flags & (SOURCE_ALS_HIGH | SOURCE_ALS_LOW):
        print('room light changed: {:.1f} lx'.format(sensor.read_lux()))
    if flags & FLAG_SUNLIGHT_PROTECT:
        print('PS sunlight protection')
    if flags & FLAG_PS_SATURATED:
        print('PS saturated')


sensor.on_interrupt(on_event)                            # Subscribe, (callback(flags), int_pin=None) → None
print('wave a hand in front of the sensor for 15 s')
time.sleep(15)
sensor.off_interrupt()                                   # Unsubscribe, () → None
print('pending', hex(sensor.poll_interrupt()))           # Pending flags, () → int
sensor.disable_interrupt(SOURCE_PS_CLOSE | SOURCE_PS_AWAY | SOURCE_ALS_HIGH | SOURCE_ALS_LOW)  # Disable sources, (source) → None

# --- ALS integration times ---
# Longer integration gives finer resolution but a smaller range.
for ms in (50, 100, 200, 400):
    sensor.set_als_integration_time(ms)                  # ALS integration time, (milliseconds) → None
    time.sleep(ms * 2 / 1000)
    print('{:3d} ms  {:.4f} lx/count  range {:7.1f} lx  {:8.2f} lx'.format(
        ms, als_sensitivity(ms), als_max_range(ms), sensor.read_lux()))
sensor.set_als_integration_time(50)

# --- PS resolution and IRED current ---
# 12-bit output saturates at 4095; a higher IRED current reaches further
# but costs current (average = pulse current × duty ratio).
for bits in (12, 16):
    sensor.set_ps_resolution(bits)                       # PS resolution, (bits 12/16) → None
    for ma in (50, 75, 100, 120, 140, 160, 180, 200):
        sensor.set_led_current(ma)                       # IRED current, (milliamperes) → None
        time.sleep(0.05)
        print('{} bit  {:3d} mA  proximity {:5d}'.format(bits, ma, sensor.read_proximity()))
sensor.set_led_current(50)
sensor.set_ps_duty(320)                                  # IRED duty, (ratio 160/320/640/1280) → None
sensor.set_ps_integration_time(1.5)                      # PS integration time, (t) → None
sensor.set_ps_multi_pulse(2)                             # Multi-pulse, (count 1/2/4/8) → None

# --- Active force: one measurement on request ---
# The PS stays in standby and measures only when triggered: the lowest
# power way to sample proximity.
sensor.set_ps_active_force(True)                         # Active-force mode, (on) → None
for _ in range(5):
    print('triggered proximity', sensor.trigger_ps())    # One PS measurement, () → int counts
    time.sleep(0.5)
sensor.set_ps_active_force(False)

# --- Logic output ---
# INT now follows the close/away state directly, e.g. to gate a backlight
# without the microcontroller.
sensor.set_ps_logic_output(True)                         # Logic-output mode, (on) → None
print('INT is now a close/away output for 5 s')
time.sleep(5)
sensor.set_ps_logic_output(False)

sensor.ps_disable()                                      # PS off, () → None
sensor.als_disable()                                     # ALS off, () → None
sensor.ps_enable()                                       # PS on, () → None
sensor.als_enable()                                      # ALS on, () → None
sensor.ps_disable()
sensor.als_disable()
print('both sensors shut down')
