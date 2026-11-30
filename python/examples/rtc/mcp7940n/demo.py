"""Demo for the MCP7940N — battery-backed clock with alarms.

Reports a previous power failure, sets the clock, enables the battery input,
waits for the oscillator, prints the time for 10 s, sets alarm 0 for the
next full minute and alarm 1 for the next second, delivers both through the
interrupt callback, keeps a boot counter in SRAM and trims by +10 ppm.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.mcp7940n import MCP7940NFull, I2C_ADDRESS, SOURCE_ALARM0, SOURCE_ALARM1

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = MCP7940NFull(connection)                           # Create MCP7940N Full driver, (connection)


def fmt(dt):
    return '{:04d}-{:02d}-{:02d} {:02d}:{:02d}:{:02d}'.format(dt[0], dt[1], dt[2], dt[4], dt[5], dt[6])


# --- Power-fail time-stamps ---
# Read them first: writing the weekday register (set_datetime, enable_battery)
# clears PWRFAIL and the stamps.
if rtc.power_failed():                                   # Read PWRFAIL, () → bool
    print('power failed:', rtc.read_power_fail_times())  # Read time-stamps, () → dict of (month, day, hour, minute)
else:
    print('no power failure logged')

# --- Set the clock and start the oscillator ---
rtc.set_datetime(2027, 1, 1, 5, 12, 0, 0)                # Write date/time, ST = 1, (year, month, day, weekday, hour, minute, second) → None
rtc.enable_battery(True)                                 # VBATEN = 1: keep time on VBAT, (on) → None
start = time.time()
while not rtc.oscillator_running() and time.time() - start < 5:  # Read OSCRUN, () → bool
    time.sleep(0.1)
print('oscillator running:', rtc.oscillator_running())

# --- The running clock ---
for _ in range(10):
    print(fmt(rtc.get_datetime()))                       # Read date/time, () → tuple
    time.sleep(1)

# --- Two alarms through the interrupt callback ---
# Alarm 0 at the next full minute (minutes match), alarm 1 at the next second.
now = rtc.get_datetime()
rtc.set_alarm(0, minute=(now[5] + 1) % 60, match='minutes')  # Program alarm, (index, minute, match) → None
rtc.set_alarm(1, second=(now[6] + 1) % 60, match='seconds')  # Program alarm, (index, second, match) → None
print('alarm 0:', rtc.get_alarm(0))                      # Decode alarm, (index) → dict
fired = []
rtc.on_interrupt(lambda flags: fired.append(flags))      # Subscribe, (callback, int_pin=None) → None
rtc.enable_interrupt(SOURCE_ALARM0 | SOURCE_ALARM1)      # ALMxEN = 1, SQWEN = 0, (source) → None
start = time.time()
seen = 0
while seen != SOURCE_ALARM0 | SOURCE_ALARM1 and time.time() - start < 65:
    seen |= rtc.poll_interrupt()                         # Read and clear alarm flags, () → int
    while fired:
        seen |= fired.pop()
    time.sleep(0.5)
print('alarm 0 fired:', bool(seen & SOURCE_ALARM0), 'alarm 1 fired:', bool(seen & SOURCE_ALARM1))
rtc.off_interrupt()                                      # Unsubscribe, () → None
rtc.disable_interrupt(SOURCE_ALARM0 | SOURCE_ALARM1)     # ALMxEN = 0, (source) → None

# --- Battery-backed SRAM: a counter that survives VCC loss ---
count = (rtc.read_sram(0, 1)[0] + 1) & 0xFF              # Read SRAM, (address, length) → bytes
rtc.write_sram(0, bytes([count]))                        # Write SRAM, (address, data) → None
print('SRAM counter:', rtc.read_sram(0, 1)[0])

# --- Digital trimming ---
rtc.set_trim(10.0)                                       # +10 ppm (add clocks), (ppm, coarse=False) → None
print('trim: {:.2f} ppm'.format(rtc.get_trim()))         # Read trim, () → float
