"""Demo for the DS1371 — elapsed-time clock with watchdog.

Checks the oscillator flag and sets the counter if needed, prints the UTC
time for 10 s, outputs a 1 Hz square wave, runs a 5-second alarm, arms a
0.5 s watchdog that is fed three times and then expires, stores three bytes
in the counter RAM and finally stops and restarts the oscillator.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.ds1371 import (
    DS1371Full, I2C_ADDRESS, SOURCE_ALARM, SOURCE_WATCHDOG, STATUS_ALARM,
)

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = DS1371Full(connection)                             # Create DS1371 Full driver, (connection)


def iso(dt):
    return '{:04d}-{:02d}-{:02d}T{:02d}:{:02d}:{:02d}Z'.format(dt[0], dt[1], dt[2], dt[4], dt[5], dt[6])


# --- A stopped oscillator means the counter is meaningless ---
# OSF is set at first power-up and after any oscillator stop; the counter
# has no epoch of its own, so seed it with Unix time (here a fixed date —
# on a networked host use the system clock).
if rtc.oscillator_stopped():                             # Read OSF, () → bool
    rtc.set_datetime(2027, 1, 1, 5, 0, 0, 0)             # Write UTC date/time, (year, month, day, weekday, hour, minute, second) → None
    print('oscillator was stopped - counter set')

# --- Elapsed-time clock: the counter is plain Unix time ---
for _ in range(10):
    print(rtc.get_seconds(), iso(rtc.get_datetime()))    # Read counter, () → int; read UTC date/time, () → tuple
    time.sleep(1)

# --- 1 Hz square wave on SQW/INT (restarted by every counter write) ---
rtc.set_square_wave(1)                                   # Square wave, (frequency_hz) → None
print('1 Hz square wave on SQW/INT, CONTROL=0x{:02X}'.format(rtc.get_control()))  # Read CONTROL, () → int
time.sleep(3)

# --- Periodic alarm: AF every 5 s, SQW/INT low until cleared ---
fired = []
rtc.on_interrupt(lambda status: fired.append(status))    # Subscribe, (callback, int_pin=None) → None
rtc.set_alarm(5, True)                                   # Periodic alarm, (seconds, enable_interrupt) → None
rtc.enable_interrupt(SOURCE_ALARM)                       # Alarm mode + INTCN/AIE/WACE, (source) → None
start = time.time()
while not fired and time.time() - start < 7:
    if rtc.poll_interrupt() & STATUS_ALARM:              # Read STATUS and clear AF, () → int
        fired.append(STATUS_ALARM)
    time.sleep(0.05)
print('alarm fired' if fired else 'alarm did not fire')
rtc.off_interrupt()                                      # Unsubscribe, () → None
if rtc.alarm_flag():                                     # Read AF, () → bool
    rtc.clear_alarm_flag()                               # Clear AF, () → None
rtc.disable_interrupt(SOURCE_ALARM)                      # Clear AIE/WACE/INTCN, (source) → None

# --- Watchdog: 2048 ticks = 0.5 s, fed three times, then left to expire ---
rtc.set_watchdog(2048)                                   # Arm watchdog, (ticks) → None
for _ in range(3):
    time.sleep(0.2)
    rtc.feed_watchdog()                                  # Reload watchdog, () → None
    print('fed watchdog, AF =', rtc.alarm_flag())
print('watchdog seed', rtc.get_watchdog(), 'ticks')      # Read counter seed (also feeds), () → int
time.sleep(0.6)
print('watchdog expired, AF =', rtc.alarm_flag())        # AF stays set during the 250 ms pulse
time.sleep(0.3)
print('after the 250 ms pulse, AF =', rtc.alarm_flag())  # AF clears itself in watchdog mode
rtc.disable_interrupt(SOURCE_WATCHDOG)                   # Clear AIE/WACE/INTCN, (source) → None

# --- With the counter disabled its three bytes are RAM ---
rtc.disable_alarm()                                      # WACE = AIE = 0, () → None
rtc.write_ram(b'\xCA\xFE\x42')                           # Write RAM, (data: 3 bytes) → None
print('RAM', ['0x{:02X}'.format(b) for b in rtc.read_ram()])  # Read RAM, () → bytes

# --- Stopping the oscillator halts the counter and sets OSF ---
rtc.stop_oscillator()                                    # EOSC = 1, () → None
time.sleep(1)
print('OSF after stop:', rtc.oscillator_stopped())
rtc.start_oscillator()                                   # EOSC = 0, () → None
rtc.clear_oscillator_flag()                              # Clear OSF, () → None
print('OSF after restart and clear:', rtc.oscillator_stopped())
