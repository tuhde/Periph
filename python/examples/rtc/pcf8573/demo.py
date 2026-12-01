"""Demo for the PCF8573 — a minute alarm clock.

Checks whether the clock survived a power failure (POWF) and sets it from
the host time if not, prints the time every second for 10 s, arms an alarm
for the next full minute (hours and minutes only) and reports it when COMP
fires, then rounds the time with adjust_time and restarts the seconds with
reset_prescaler.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.pcf8573 import PCF8573Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = PCF8573Full(connection)                            # Create PCF8573 Full driver, (connection)


def fmt(t):
    month, day, hour, minute = t
    return '{:02d}-{:02d} {:02d}:{:02d}'.format(month, day, hour, minute)


# --- Has the clock kept time? ---
# POWF is latched after a power failure; the counters are undefined then.
failed = rtc.power_failed()                              # Read power-fail flag, () → bool
print('power failed:', failed)
if failed:
    t = time.localtime()
    rtc.set_time(t[1], t[2], t[3], t[4])                 # Write clock, (month, day, hour, minute) → None
    print('clock set from the host time')
    print('flags (noda, comp, powf, sec, min):', rtc.read_flags())  # Read flags byte, () → (noda, comp, powf, sec_level, min_level)

# --- Show the time ---
# The chip has no seconds register, so the minute changes without warning.
for _ in range(10):
    print(fmt(rtc.get_time()))                           # Read clock, () → (month, day, hour, minute)
    time.sleep(1)

# --- Alarm at the next full minute ---
# With NODA set only hours and minutes are compared; COMP is set 4 ms after
# the minute counter advances and stays set until cleared.
month, day, hour, minute = rtc.get_time()                # Read clock, () → (month, day, hour, minute)
minute += 1
if minute == 60:
    minute = 0
    hour = (hour + 1) % 24
rtc.clear_alarm_flag()                                   # Clear alarm flag, () → None
rtc.set_alarm(month, day, hour, minute)                  # Write alarm, (month, day, hour, minute) → None
rtc.set_compare_date(False)                              # Select date compare, (compare_date bool) → None
print('alarm set for', fmt(rtc.get_alarm()))             # Read alarm, () → (month, day, hour, minute)

events = []
rtc.on_interrupt(lambda flags: events.append(flags))     # Subscribe to alarms, (callback, int_pin=None) → None
deadline = time.time() + 65
while not events and time.time() < deadline:
    if rtc.poll_interrupt():                             # Poll & clear COMP, () → bool
        events.append(0)
    time.sleep(0.5)
rtc.off_interrupt()                                      # Unsubscribe, () → None
print('ALARM at', fmt(rtc.get_time()) if events else 'no alarm within 65 s')
print('alarm flag now:', rtc.alarm_flag())               # Read alarm flag, () → bool
rtc.clear_alarm_flag()                                   # Clear alarm flag, () → None

# --- Trim the time ---
# adjust_time rounds to the nearest minute; reset_prescaler restarts the
# seconds at 0 (call it on a known second boundary).
rtc.adjust_time()                                        # Round to the nearest minute, () → None
rtc.reset_prescaler()                                    # Restart the seconds, () → None
print('after adjust:', fmt(rtc.get_time()))              # Read clock, () → (month, day, hour, minute)

# --- Leap day ---
# There is no year register: in a leap year write 29 February yourself on
# 28 February before midnight. Here only the current day is rewritten.
rtc.set_day(rtc.get_time()[1])                           # Write days counter, (day 1–31) → None
rtc.clear_power_failed()                                 # Clear power-fail flag, () → None
print('done')
