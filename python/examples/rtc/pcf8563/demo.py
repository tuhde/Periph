"""Demo for the PCF8563 — an alarm clock.

Checks whether the clock survived (voltage-low flag), sets it if not, prints
the time for 10 s, arms an alarm for the next full minute and reports it
through the INT callback, runs a 3 s one-shot countdown, then puts a 1 Hz
square wave on CLKOUT for a few seconds.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.pcf8563 import (
    PCF8563Full, I2C_ADDRESS, SOURCE_ALARM, SOURCE_TIMER,
)

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = PCF8563Full(connection)                            # Create PCF8563 Full driver, (connection)


def fmt(dt):
    year, month, day, weekday, hour, minute, second = dt
    return '{:04d}-{:02d}-{:02d} {:02d}:{:02d}:{:02d}'.format(year, month, day, hour, minute, second)


# --- Has the clock kept time? ---
# VL is set at power-up and whenever VDD dropped below the low-voltage
# threshold; the time can only be trusted again after it has been set.
valid = rtc.clock_valid()                                # Query clock integrity, () → bool
print('clock valid:', valid)
if not valid:
    t = time.localtime()
    rtc.set_datetime(t[0], t[1], t[2], (t[6] + 1) % 7, t[3], t[4], t[5])  # Write calendar clock, (year, month, day, weekday 0=Sun, hour, minute, second) → None
    print('clock set from the host time')

# --- Show the time ---
for _ in range(10):
    print(fmt(rtc.get_datetime()))                       # Read calendar clock, () → (year, month, day, weekday, hour, minute, second)
    time.sleep(1)

# --- Alarm at the next full minute ---
# The alarm has minute resolution: matching on the minute alone fires once
# the seconds roll over to 00.
events = []


def on_event(flags):
    events.append(flags)


now = rtc.get_datetime()                                 # Read calendar clock, () → (year, month, day, weekday, hour, minute, second)
next_minute = (now[5] + 1) % 60
rtc.set_alarm(minute=next_minute)                        # Configure alarm, (minute=None, hour=None, day=None, weekday=None) → None
rtc.enable_interrupt(SOURCE_ALARM)                       # Enable sources, (source) → None
rtc.on_interrupt(on_event)                               # Subscribe to interrupts, (callback, int_pin=None) → None
print('alarm set for minute', next_minute)
deadline = time.ticks_add(time.ticks_ms(), 65_000)
while not any(f & SOURCE_ALARM for f in events) and time.ticks_diff(deadline, time.ticks_ms()) > 0:
    time.sleep_ms(200)
print('ALARM at', fmt(rtc.get_datetime()))               # Read calendar clock, () → (year, month, day, weekday, hour, minute, second)
rtc.disable_alarm()                                      # Disable alarm, () → None

# --- 3 s one-shot countdown ---
# The timer reloads automatically; stop it after the first TF to make it
# one-shot.
events.clear()
rtc.configure_timer(3, '1hz')                            # Start countdown timer, (value 1–255, source, pulsed=False) → None
rtc.enable_interrupt(SOURCE_TIMER)                       # Enable sources, (source) → None
start = time.ticks_ms()
while not any(f & SOURCE_TIMER for f in events) and time.ticks_diff(time.ticks_ms(), start) < 5000:
    time.sleep_ms(100)
print('timer expired after {} ms'.format(time.ticks_diff(time.ticks_ms(), start)))
rtc.disable_interrupt(SOURCE_ALARM | SOURCE_TIMER)       # Disable sources, (source) → None
rtc.disable_timer()                                      # Stop timer, () → None
rtc.off_interrupt()                                      # Unsubscribe, () → None

# --- 1 Hz on CLKOUT, then off ---
# Probe the CLKOUT pin (open drain, needs a pull-up) to see the square wave.
rtc.set_clock_output(1)                                  # Drive CLKOUT, (frequency_hz 32768|1024|32|1|None) → None
print('CLKOUT 1 Hz for 5 s')
time.sleep(5)
rtc.set_clock_output(None)                               # Drive CLKOUT, (frequency_hz 32768|1024|32|1|None) → None
print('CLKOUT off')
