"""Complete example for the PCF8573 — exercise every method in the public API.

Constructs the Full driver, sets and reads the clock, handles the power-fail
flag, reads the flags byte, configures the alarm and NODA, clears the COMP
flag, adjusts the time, resets the prescaler, writes the days counter and
runs the interrupt API.
"""

from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.pcf8573 import PCF8573Full, I2C_ADDRESS, FLAG_COMP

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = PCF8573Full(connection)                            # Create PCF8573 Full driver, (connection)
                                                         # no bus access in the constructor

rtc.set_time(9, 23, 14, 30)                              # Write clock, (month 1–12, day 1–31, hour 0–23, minute 0–59) → None
                                                         # one execute-address write, then prescaler reset; clears POWF
now = rtc.get_time()                                     # Read clock, () → (month, day, hour, minute)
                                                         # no seconds, weekday or year on this chip
failed = rtc.power_failed()                              # Read power-fail flag, () → bool
                                                         # latched; the counters are undefined after a power failure
rtc.clear_power_failed()                                 # Clear power-fail flag, () → None
                                                         # rewrites the time counter unchanged
noda, comp, powf, sec_level, min_level = rtc.read_flags()  # Read flags byte, () → (noda, comp, powf, sec_level, min_level)
                                                         # sec_level / min_level are the SEC and MIN output levels

rtc.set_alarm(9, 24, 7, 0)                               # Write alarm, (month, day, hour, minute) → None
                                                         # compared with the time counter once per minute
alarm = rtc.get_alarm()                                  # Read alarm, () → (month, day, hour, minute)
rtc.set_compare_date(False)                              # Select date compare, (compare_date bool) → None
                                                         # False sets NODA: the alarm matches hours and minutes every day
alarm_set = rtc.alarm_flag()                             # Read alarm flag, () → bool
                                                         # COMP; the COMP output is high while it is set
rtc.clear_alarm_flag()                                   # Clear alarm flag, () → None
                                                         # control 0x60

rtc.adjust_time()                                        # Round to the nearest minute, () → None
                                                         # seconds < 30: −seconds, ≥ 30: carry into the minutes
rtc.reset_prescaler()                                    # Restart the seconds, () → None
                                                         # seconds count from 0, no minute carry
rtc.set_day(29)                                          # Write days counter, (day 1–31) → None
                                                         # inserts 29 February in a leap year


def on_alarm(flags):
    print('alarm, flags=0x{:02X}'.format(flags))


rtc.on_interrupt(on_alarm)                               # Subscribe to alarms, (callback, int_pin=None) → None
                                                         # COMP rising edge, or 1 s polling without a pin
fired = rtc.poll_interrupt()                             # Poll & clear COMP, () → bool
rtc.off_interrupt()                                      # Unsubscribe, () → None

print(now, 'power failed', failed, 'flags', noda, comp, powf, sec_level, min_level)
print('alarm', alarm, 'comp', alarm_set, 'fired', fired, 'mask', FLAG_COMP)
