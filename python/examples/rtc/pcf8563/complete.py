"""Complete example for the PCF8563 — exercise every method in the public API.

Constructs the Full driver, sets and reads the calendar clock, handles the
voltage-low flag and the STOP bit, configures the alarm and countdown timer,
drives CLKOUT, writes the century bit and runs the flag and interrupt API.
"""

from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.pcf8563 import (
    PCF8563Full, I2C_ADDRESS, SOURCE_ALARM, SOURCE_TIMER,
)

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = PCF8563Full(connection)                            # Create PCF8563 Full driver, (connection)
                                                         # reads the control registers as a bus check; no writes

rtc.set_datetime(2026, 9, 23, 3, 14, 30, 0)              # Write calendar clock, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → None
                                                         # one burst 0x02–0x08; clears VL, C = 0
dt = rtc.get_datetime()                                  # Read calendar clock, () → (year, month, day, weekday, hour, minute, second)
                                                         # one burst read; the counters are frozen during the access
valid = rtc.clock_valid()                                # Query clock integrity, () → bool
                                                         # False after power-up or a brown-out (VL = 1)
rtc.clear_vl()                                           # Clear voltage-low flag, () → None
                                                         # rewrites the seconds value unchanged
rtc.stop()                                               # Stop the clock, () → None
                                                         # STOP = 1; CLKOUT at 32.768 kHz keeps running
rtc.start()                                              # Release the clock, () → None
                                                         # first increment within one 8.192 kHz cycle

rtc.set_alarm(minute=0, hour=9)                          # Configure alarm, (minute=None, hour=None, day=None, weekday=None) → None
                                                         # fires daily at 09:00; None fields are ignored in the match
alarm = rtc.get_alarm()                                  # Read alarm, () → (minute, hour, day, weekday)
                                                         # disabled fields decode as None
alarm_set = rtc.alarm_flag()                             # Read alarm flag, () → bool
rtc.clear_alarm_flag()                                   # Clear alarm flag, () → None
                                                         # writes AF = 0 and TF = 1 (unchanged)
rtc.disable_alarm()                                      # Disable alarm, () → None
                                                         # all AE_x = 1 and AIE = 0

rtc.configure_timer(10, '1hz', pulsed=False)             # Start countdown timer, (value 1–255, source "4096hz"|"64hz"|"1hz"|"1_60hz", pulsed=False) → None
                                                         # 10 / 1 Hz = 10 s period, then TF is set
remaining = rtc.read_timer()                             # Read timer counter, () → int
                                                         # live value, read twice until consistent
timer_set = rtc.timer_flag()                             # Read timer flag, () → bool
rtc.clear_timer_flag()                                   # Clear timer flag, () → None
rtc.disable_timer()                                      # Stop timer, () → None
                                                         # TE = 0, TD = 11 (1/60 Hz) for power saving

rtc.set_clock_output(1)                                  # Drive CLKOUT, (frequency_hz 32768|1024|32|1|None) → None
                                                         # 1 Hz square wave on the open-drain CLKOUT pin
rtc.set_clock_output(None)                               # Drive CLKOUT, (frequency_hz 32768|1024|32|1|None) → None
                                                         # None = high impedance, saves power
rtc.set_century(0)                                       # Write century bit, (value 0|1) → None
                                                         # toggled by the chip at the 99 → 00 rollover


def on_event(flags):
    print('interrupt flags=0x{:02X}'.format(flags))


rtc.on_interrupt(on_event)                               # Subscribe to interrupts, (callback, int_pin=None) → None
                                                         # falls back to 1 s polling when no INT pin is wired
rtc.enable_interrupt(SOURCE_ALARM | SOURCE_TIMER)        # Enable sources, (source) → None
                                                         # sets AIE and TIE
flags = rtc.poll_interrupt()                             # Poll & clear flags, () → int
                                                         # returns AF/TF and clears the ones that were set
rtc.disable_interrupt(SOURCE_ALARM | SOURCE_TIMER)       # Disable sources, (source) → None
rtc.off_interrupt()                                      # Unsubscribe, () → None

print(dt, 'valid={}'.format(valid))
print('alarm', alarm, 'af', alarm_set, 'timer', remaining, 'tf', timer_set)
print('flags=0x{:02X}'.format(flags))
