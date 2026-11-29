"""Complete example for the DS1371 — exercise every method in the public API.

Constructs the Full driver, sets and reads the counter, drives the square
wave, runs the periodic alarm and the watchdog, uses the 24-bit counter as
RAM, controls the oscillator and subscribes to the interrupt.
"""

from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.ds1371 import (
    DS1371Full, I2C_ADDRESS, SOURCE_ALARM, SOURCE_WATCHDOG,
)

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = DS1371Full(connection)                             # Create DS1371 Full driver, (connection)

rtc.set_seconds(1798761600)                              # Write 32-bit counter, (seconds) → None
                                                          # one 4-byte write; resets the divider chain and clears OSF
seconds = rtc.get_seconds()                              # Read 32-bit counter, () → int s
rtc.set_datetime(2027, 1, 1, 5, 12, 0, 0)               # Write UTC date/time, (year, month, day, weekday, hour, minute, second) → None
                                                          # converted to Unix seconds; weekday is only range-checked
dt = rtc.get_datetime()                                  # Read UTC date/time, () → (year, month, day, weekday, hour, minute, second)

stopped = rtc.oscillator_stopped()                       # Read oscillator stop flag, () → bool
rtc.clear_oscillator_flag()                              # Clear OSF, () → None
rtc.stop_oscillator()                                    # Stop oscillator (EOSC = 1), () → None
                                                          # low-power standby; the counter halts and OSF is set
rtc.start_oscillator()                                   # Start oscillator (EOSC = 0), () → None
control = rtc.get_control()                              # Read CONTROL, () → int

rtc.set_square_wave(1)                                   # Square wave on SQW/INT, (frequency_hz: 1/4096/8192/32768/None) → None
                                                          # INTCN = 0; None selects interrupt mode with AIE = 0 (pin idle)

rtc.disable_alarm()                                      # Disable counter (WACE = AIE = 0), () → None
rtc.write_ram(b'\x12\x34\x56')                           # Write the 3 counter bytes as RAM, (data: 3 bytes) → None
ram = rtc.read_ram()                                     # Read the 3 counter bytes as RAM, () → bytes

rtc.set_alarm(5, True)                                   # Periodic alarm, (seconds: 1..16777215, enable_interrupt=True) → None
                                                          # AF is set every 5 s; SQW/INT low until AF is cleared
flag = rtc.alarm_flag()                                  # Read AF, () → bool
rtc.clear_alarm_flag()                                   # Clear AF, () → None

rtc.set_watchdog(2048)                                   # Arm watchdog, (ticks: 1..16777215) → None
                                                          # timeout = ticks / 4096 s = 0.5 s; WDS must be low
rtc.feed_watchdog()                                      # Reload watchdog, () → None
ticks = rtc.get_watchdog()                               # Read counter seed, () → int
                                                          # reading the counter also reloads the watchdog


def on_alarm(status):
    print('alarm status=0x{:02X}'.format(status))


rtc.on_interrupt(on_alarm)                               # Subscribe to interrupts, (callback, int_pin=None) → None
                                                          # callback gets the pre-clear STATUS byte when AF was set
rtc.enable_interrupt(SOURCE_ALARM)                       # Alarm/watchdog mode + INTCN/AIE/WACE, (source) → None
status = rtc.poll_interrupt()                            # Read STATUS and clear AF, () → int
rtc.disable_interrupt(SOURCE_ALARM)                      # Clear AIE, WACE and INTCN, (source) → None
rtc.off_interrupt()                                      # Unsubscribe, () → None

print('seconds', seconds, 'datetime', dt, 'osf', stopped, 'control 0x{:02X}'.format(control))
print('ram', ram, 'af', flag, 'watchdog', ticks, 'status 0x{:02X}'.format(status), SOURCE_WATCHDOG)
