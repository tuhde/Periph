"""Demo for the MAX31341 — low-power clock with alarm and timer.

Reads the revision, sets the clock if the oscillator had stopped, prints the
time for 10 s, waits for an alarm five seconds ahead, runs a repeating 2 s
countdown with pause/resume, outputs a 1 Hz square wave, stores a message in
the RAM, shows the trickle-charger, comparator and digital-input settings
and finally enters and leaves the 5 nA data-retention mode.
"""

import time
from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.max31341 import (
    MAX31341Full, I2C_ADDRESS, SOURCE_ALARM1, SOURCE_TIMER, SOURCE_ANALOG, SOURCE_DIGITAL,
)

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = MAX31341Full(connection)                           # Create MAX31341 Full driver, (connection)
print('MAX31341 revision', rtc.revision())               # Read REVID, () → int


def fmt(dt):
    return '{:04d}-{:02d}-{:02d} {:02d}:{:02d}:{:02d}'.format(dt[0], dt[1], dt[2], dt[4], dt[5], dt[6])


# --- A stopped oscillator means the time is not valid ---
# OSF is set after the first power-up; the chip comes out of reset with the
# oscillator off, which the constructor fixes. Set a known time once.
if rtc.oscillator_stopped():                             # Read and consume OSF, () → bool
    rtc.set_datetime(2027, 1, 1, 5, 12, 0, 0)            # Write date/time, (year, month, day, weekday, hour, minute, second) → None
    print('oscillator had stopped - clock set')
rtc.clear_flags()                                        # Drop stale flags, () → int
rtc.set_timeout(True)                                    # Keep the I²C bus timeout, (enabled) → None

# --- The running clock ---
for _ in range(10):
    print(fmt(rtc.get_datetime()))                       # Read date/time, () → tuple
    time.sleep(1)

# --- Alarm 1 five seconds ahead (hour, minute and second match) ---
now = rtc.get_datetime()
total = now[4] * 3600 + now[5] * 60 + now[6] + 5
rtc.set_alarm(1, second=total % 60, minute=(total // 60) % 60, hour=(total // 3600) % 24)  # Program alarm, (index, second, minute, hour) → None
print('alarm 1 set:', rtc.get_alarm(1))                  # Decode alarm, (index) → dict
fired = []
rtc.on_interrupt(lambda status: fired.append(status))    # Subscribe, (callback, int_pin=None) → None
rtc.enable_interrupt(SOURCE_ALARM1)                      # A1IE + INTCN = 1, (source) → None
start = time.time()
while not fired and time.time() - start < 8:
    status = rtc.poll_interrupt()                        # Read and clear flags, () → int
    print('flags 0x{:02X}'.format(status))
    if status & SOURCE_ALARM1:
        fired.append(status)
    time.sleep(0.5)
print('alarm 1 fired' if fired else 'alarm 1 did not fire')
rtc.off_interrupt()                                      # Unsubscribe, () → None
rtc.disable_interrupt(SOURCE_ALARM1)                     # Clear A1IE, (source) → None
rtc.disable_alarm(1)                                     # A1IE = 0, (index) → None
print('alarm 1 flag now', rtc.alarm_flag(1))             # Read and consume A1F, (index) → bool

# --- Repeating countdown: 32 counts at 16 Hz = 2 s ---
rtc.set_timer(32, 16, repeat=True)                       # Countdown, (count, frequency_hz, repeat) → None
for _ in range(3):
    time.sleep(2.1)
    print('timer flag', bool(rtc.clear_flags() & SOURCE_TIMER), 'count', rtc.read_timer())  # Read Timer_Count, () → int
rtc.pause_timer()                                        # TPAUSE = 1, () → None
held = rtc.read_timer()
time.sleep(1)
print('paused at', held, '-> still', rtc.read_timer())
rtc.resume_timer()                                       # TPAUSE = 0, () → None
rtc.stop_timer()                                         # TE = 0, () → None

# --- 1 Hz square wave on INTB/CLKOUT ---
rtc.set_external_clock(None)                             # Internal oscillator, (frequency) → None
rtc.set_square_wave(1)                                   # Square wave, (frequency_hz) → None
print('1 Hz square wave on INTB/CLKOUT')
time.sleep(3)

# --- 64 bytes of RAM ---
rtc.write_ram(0, b'hello MAX31341')                      # Write RAM, (address, data) → None
print('RAM:', rtc.read_ram(0, 14))                       # Read RAM, (address, length) → bytes

# --- Backup supply on AIN ---
# Only with a super-capacitor or rechargeable cell on AIN: power management
# with automatic switch-over and a 3 kΩ trickle charger. Skipped by default.
SUPERCAP_ATTACHED = False
if SUPERCAP_ATTACHED:
    rtc.set_power_management(None)                       # D_MODE = 01, automatic, (manual_backup) → None
    rtc.set_trickle_charger(3)                           # 3 kΩ + Schottky, (resistor_kohm, diode) → None
else:
    rtc.set_trickle_charger(None)                        # Charger off
    print('trickle charger skipped (no super-capacitor)')

# --- Analog comparator and digital input ---
# Drive AIN across 1.7 V (or toggle D1) during the next 3 s to see the flags.
rtc.set_comparator(1.7, rising=False)                    # D_MODE = 00, BREF, AIP, (threshold_v, rising) → None
rtc.set_digital_interrupt_polarity(False)                # D1 falling edge, (rising) → None
rtc.clear_flags()
time.sleep(3)
flags = rtc.clear_flags()
print('analog flag', bool(flags & SOURCE_ANALOG), 'digital flag', bool(flags & SOURCE_DIGITAL))

# --- Data retention: 5 nA, the clock stops ---
before = rtc.get_datetime()
rtc.enter_data_retention()                               # DATA_RETEN, then OSCONZ, () → None
time.sleep(2)
rtc.exit_data_retention()                                # back to normal operation, () → None
print('before', fmt(before), 'after', fmt(rtc.get_datetime()), 'RAM kept:', rtc.read_ram(0, 5))

# --- Stopping the oscillator sets OSF ---
rtc.stop_oscillator()                                    # OSCONZ = 1, () → None
time.sleep(1)
rtc.start_oscillator()                                   # OSCONZ = 0, () → None
print('OSF after stop/start:', rtc.oscillator_stopped())
rtc.soft_reset()                                         # SWRSTN 0 → 1, () → None
