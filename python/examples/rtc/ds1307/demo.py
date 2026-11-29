"""Demo for the DS1307 — a battery-backed clock with a scratch-pad RAM.

Checks whether the clock holds a valid time and sets a fixed date and time
if it was halted, prints the time every second for 10 s, switches to
12-hour mode and back, halts and restarts the oscillator, outputs a 1 Hz
square wave and then a static high/low level on SQW/OUT, stores a short
message in the battery-backed RAM and reads it back, and finally invites
you to cycle the main supply to see that time and RAM survive on the
backup cell (skipped unless ``--battery`` is passed).
"""

import sys
import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.ds1307 import DS1307Full, I2C_ADDRESS

BATTERY = '--battery' in getattr(sys, 'argv', [])

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = DS1307Full(connection)                             # Create DS1307 Full driver, (connection)


def show():
    year, month, day, weekday, hour, minute, second = rtc.get_datetime()  # Read calendar clock, () → (year, month, day, weekday, hour, minute, second)
    print('{:04d}-{:02d}-{:02d} {:02d}:{:02d}:{:02d}'.format(
        year, month, day, hour, minute, second))


# --- Is the stored time valid? ---
# A fresh chip (or one whose backup cell was missing) powers up with CH = 1:
# the oscillator is stopped and the time is meaningless. set_datetime writes
# all seven registers in one transaction and clears CH, starting the clock.
if not rtc.valid():                                      # Query time validity, () → bool
    rtc.set_datetime(2026, 11, 29, 7, 12, 0, 0)          # Write calendar clock, (year, month, day, weekday 1=Mon…7=Sun, hour, minute, second) → None
    print('clock was halted: set to 2026-11-29 12:00:00')
print('running:', rtc.is_running())                      # Query oscillator, () → bool

# --- Watch it tick ---
for _ in range(10):
    show()
    time.sleep(1)

# --- 12-hour mode ---
# The chip can count in 12-hour AM/PM format; the driver still returns 0–23,
# so only the raw HOURS register changes (bit 6 = 12-hour, bit 5 = PM).
rtc.set_hour_mode(True)                                  # Select 12/24-hour mode, (hour12) → None
print('12-hour mode, time', rtc.get_time())              # Read time, () → (hour, minute, second)
rtc.set_hour_mode(False)                                 # Back to 24-hour mode, (hour12) → None

# --- Halt and restart ---
# While halted (CH = 1) the time stands still and the backup current drops.
rtc.halt()                                               # Stop the oscillator, () → None
before = rtc.get_time()
time.sleep(2)
print('halted for 2 s:', before, '->', rtc.get_time())
rtc.start()                                              # Start the oscillator, () → None

# --- Correct the time and date separately ---
hour, minute, second = rtc.get_time()
rtc.set_time(hour, minute, 0)                            # Write time, (hour, minute, second) → None
rtc.set_date(2026, 11, 29, 7)                            # Write date, (year, month, day, weekday) → None
print('date:', rtc.get_date())                           # Read date, () → (year, month, day, weekday)

# --- SQW/OUT ---
# Connect an LED (with resistor) or a scope to SQW/OUT with a pull-up. At
# 1 Hz the LED blinks; the clock registers update on its falling edge.
rtc.set_square_wave(1)                                   # Enable square wave, (frequency_hz 1|4096|8192|32768|None) → None
print('1 Hz square wave for 5 s, CONTROL=0x{:02X}'.format(rtc.get_control()))  # Read CONTROL, () → int
time.sleep(5)
rtc.set_output(False)                                    # Drive SQW/OUT as a level, (level) → None
print('static low for 2 s')
time.sleep(2)
rtc.set_output(True)
print('static high (released), CONTROL=0x{:02X}'.format(rtc.get_control()))

# --- Battery-backed RAM ---
# 56 bytes survive a power loss as long as the backup cell is fitted.
rtc.write_ram(0, b'hello DS1307')                        # Write battery-backed RAM, (address 0–55, data) → None
print('RAM:', rtc.read_ram(0, 12))                       # Read battery-backed RAM, (address 0–55, length) → bytes

# --- Power cycle (only with a backup cell) ---
# Manual step: remove the 5 V supply for a few seconds while the 3 V cell on
# VBAT stays connected, then restore it. Time keeps running and the RAM keeps
# the message.
if BATTERY:
    print('remove VCC briefly now, then restore it ...')
    time.sleep(15)
    show()
    print('RAM after power cycle:', rtc.read_ram(0, 12))
