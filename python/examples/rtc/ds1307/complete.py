"""Complete example for the DS1307 — exercise every method in the public API.

Constructs the Full driver, sets and reads the calendar clock, halts and
restarts the oscillator, uses the partial time/date access and the 12/24-
hour switch, drives SQW/OUT as a square wave and as a static level, and
round-trips the 56-byte battery-backed RAM.
"""

from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.ds1307 import DS1307Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = DS1307Full(connection)                             # Create DS1307 Full driver, (connection)
                                                         # reads SECONDS once, no writes

rtc.set_datetime(2026, 11, 29, 7, 14, 30, 0)             # Write calendar clock, (year 2000–2099, month, day, weekday 1=Mon…7=Sun, hour, minute, second) → None
                                                         # one 7-byte write; CH = 0 starts the oscillator, 24-hour mode
dt = rtc.get_datetime()                                  # Read calendar clock, () → (year, month, day, weekday, hour, minute, second)
                                                         # one burst read of 0x00–0x06; hour is always 0–23
running = rtc.is_running()                               # Query oscillator, () → bool
                                                         # True when SECONDS.CH = 0
ok = rtc.valid()                                         # Query time validity, () → bool
                                                         # False after a first power-up or a lost backup cell
rtc.halt()                                               # Stop the oscillator, () → None
                                                         # CH = 1: minimises the backup current
rtc.start()                                              # Start the oscillator, () → None
                                                         # CH = 0, the seconds value is kept

rtc.set_time(9, 5, 0)                                    # Write time, (hour 0–23, minute, second) → None
                                                         # keeps CH and the current 12/24-hour mode
hour, minute, second = rtc.get_time()                    # Read time, () → (hour, minute, second)
rtc.set_date(2026, 11, 30, 1)                            # Write date, (year, month, day, weekday 1=Mon…7=Sun) → None
year, month, day, weekday = rtc.get_date()               # Read date, () → (year, month, day, weekday)

rtc.set_hour_mode(True)                                  # Select 12/24-hour mode, (hour12) → None
                                                         # re-enters the current hour in the new format
rtc.set_hour_mode(False)                                 # Back to 24-hour mode, (hour12) → None

rtc.set_square_wave(1)                                   # Enable square wave, (frequency_hz 1|4096|8192|32768|None) → None
                                                         # SQWE = 1; open-drain SQW/OUT needs a pull-up
rtc.set_square_wave(None)                                # Disable square wave, (None) → None
                                                         # SQWE = 0, the pin follows OUT
rtc.set_output(True)                                     # Drive SQW/OUT as a level, (level) → None
                                                         # SQWE = 0, OUT = 1: open drain released
control = rtc.get_control()                              # Read CONTROL, () → int
                                                         # OUT bit 7, SQWE bit 4, RS bits 1:0

rtc.write_ram(0, b'Periph')                              # Write battery-backed RAM, (address 0–55, data) → None
                                                         # starts at register 0x08 + address, no wrap past 55
data = rtc.read_ram(0, 6)                                # Read battery-backed RAM, (address 0–55, length) → bytes

print(dt, 'running={} valid={}'.format(running, ok))
print('{:02d}:{:02d}:{:02d}'.format(hour, minute, second), (year, month, day, weekday))
print('CONTROL=0x{:02X}'.format(control), data)
