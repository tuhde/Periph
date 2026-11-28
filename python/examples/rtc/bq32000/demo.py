"""Demo for the BQ32000 — a backup clock that keeps time without main power.

Checks the oscillator-fail flag and seeds the clock from the host time on
first use, prints the time for 10 s, trims the oscillator by +12.2 ppm,
outputs the 1 Hz calibration signal on IRQ for 5 s, and invites you to pull
VCC to watch the clock keep running from the backup supply. Pass
``--supercap`` to enable the trickle charger (only with a supercap).
"""

import sys
import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.bq32000 import BQ32000Full, I2C_ADDRESS

SUPERCAP = '--supercap' in getattr(sys, 'argv', [])

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = BQ32000Full(connection)                            # Create BQ32000 Full driver, (connection)


def show():
    year, month, day, weekday, hour, minute, second = rtc.get_datetime()  # Read calendar clock, () → (year, month, day, weekday, hour, minute, second)
    print('{:04d}-{:02d}-{:02d} {:02d}:{:02d}:{:02d}'.format(
        year, month, day, hour, minute, second))


# --- Is the stored time valid? ---
# OF is always set after the very first power-up and after any oscillator
# dropout. In that case the oscillator is force-started (STOP 1 → 0) and the
# clock is seeded from the host time; set_datetime also clears OF.
failed = rtc.oscillator_failed()                         # Query oscillator-fail flag, () → bool
print('oscillator_failed:', failed)
if failed:
    rtc.stop_oscillator()                                # Stop the oscillator, () → None
    rtc.start_oscillator()                               # Start the oscillator, () → None
    t = time.localtime()
    rtc.set_datetime(max(t[0], 2000), t[1], t[2], (t[6] + 1) % 7, t[3], t[4], t[5])  # Write calendar clock, (year, month, day, weekday 0=Sun, hour, minute, second) → None
    print('clock seeded from host time')

# --- Watch it tick ---
for _ in range(10):
    show()
    time.sleep(1)

# --- Trim the crystal ---
# +12.2 ppm slows the clock by the nearest step (6 × 2.03 ppm = +12.21 ppm).
# Verify the direction with a frequency counter on the 1 Hz output.
rtc.set_calibration(12.2)                                # Set calibration, (ppm −126.5…+63.5) → None
print('calibration: {:.2f} ppm'.format(rtc.get_calibration()))  # Read calibration, () → float ppm

# --- 1 Hz calibration signal on IRQ for 5 s ---
# Connect a frequency counter or scope to IRQ (pull-up to VCC). The 1 Hz
# output includes the ppm adjustment; 512 Hz would not.
rtc.set_calibration_output(1)                            # Output test signal on IRQ, (hz 512|1|None) → None
time.sleep(5)
rtc.set_calibration_output(None)                         # Turn the test signal off, (None) → None

# --- Optional: charge a supercap ---
if SUPERCAP:
    rtc.enable_trickle_charge()                          # Enable trickle charger, (fet_bypass=False) → None
    print('trickle charger enabled (supercap)')

# --- Backup switchover ---
# Manual step: disconnect VCC for a few seconds while VBACK (coin cell or
# supercap) stays connected, then reconnect it. The clock keeps running;
# wait > 1 s after VCC returns before trusting the registers.
print('disconnect VCC briefly now, then reconnect it ...')
time.sleep(15)
time.sleep(1.1)
show()
