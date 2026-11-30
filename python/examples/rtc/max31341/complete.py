"""Complete example for the MAX31341 — exercise every method in the public API.

Constructs the Full driver, sets and reads the clock, controls the
oscillator, programs both alarms and the countdown timer, drives the square
wave and the external-clock input, configures the comparator, power
management and trickle charger, uses the RAM and subscribes to interrupts.
"""

from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.max31341 import (
    MAX31341Full, I2C_ADDRESS, SOURCE_ALARM1, SOURCE_TIMER, STATUS_OSC_STOP,
)

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = MAX31341Full(connection)                           # Create MAX31341 Full driver, (connection)
                                                          # leaves reset and starts the oscillator if needed

rtc.set_datetime(2027, 1, 1, 5, 12, 0, 0)               # Write date/time, (year, month, day, weekday, hour, minute, second) → None
                                                          # one burst, then Set_RTC pulse (10 ms); runs one second later
dt = rtc.get_datetime()                                  # Read date/time, () → (year, month, day, weekday, hour, minute, second)
rev = rtc.revision()                                     # Read REVID, () → int

stopped = rtc.oscillator_stopped()                       # Read and consume OSF, () → bool
                                                          # Int_status_reg clears on read; other flags are kept
rtc.stop_oscillator()                                    # OSCONZ = 1, () → None
rtc.start_oscillator()                                   # OSCONZ = 0, () → None
rtc.soft_reset()                                         # SWRSTN 0 → 1, () → None

rtc.set_alarm(1, second=30, minute=0, hour=12)          # Program alarm, (index, second=None, minute=None, hour=None, day=None, date=None) → None
                                                          # None fields are masked; also sets A1IE/A2IE
rtc.set_alarm(2, minute=0, hour=7, day=1)               # Alarm 2 has no seconds; day = weekday match, date = day of month
alarm1 = rtc.get_alarm(1)                                # Decode alarm, (index) → dict
flag = rtc.alarm_flag(1)                                 # Read and consume A1F/A2F, (index) → bool
rtc.disable_alarm(2)                                     # A2IE = 0, (index) → None
flags = rtc.clear_flags()                                # Read all flags and drop them, () → int

rtc.set_timer(32, 16, repeat=True)                       # Countdown, (count: 1..255, frequency_hz: 1024/256/64/16, repeat=False) → None
                                                          # TIF every 32 / 16 Hz = 2 s
rtc.pause_timer()                                        # TPAUSE = 1, () → None
count = rtc.read_timer()                                 # Read Timer_Count, () → int
rtc.resume_timer()                                       # TPAUSE = 0, () → None
rtc.stop_timer()                                         # TE = 0, () → None

rtc.set_square_wave(1)                                   # Square wave on INTB/CLKOUT, (frequency_hz: 1/4096/8192/32768/None) → None
                                                          # None = INTCN 1 (INTB carries interrupts)
rtc.set_external_clock(None)                             # Sync input on INTA/CLKIN, (frequency: 1/50/60/32768/None) → None
                                                          # None = internal oscillator

rtc.set_comparator(2.0, rising=False)                    # AIN comparator, (threshold_v: 1.3/1.7/2.0/2.2, rising=False) → None
rtc.set_power_management(None)                          # AIN = backup supply, (manual_backup: None/True/False) → None
                                                          # None = automatic switch-over; analog flag = power fail
rtc.set_trickle_charger(None, diode=False)               # Trickle charger, (resistor_kohm: 3/6/11/None, diode=False) → None
                                                          # None = off; only enable with a rechargeable cell on AIN
rtc.set_digital_interrupt_polarity(True)                 # D1 edge, (rising) → None
rtc.set_timeout(True)                                    # I²C bus timeout, (enabled) → None

rtc.enter_data_retention()                               # DATA_RETEN = 1, OSCONZ = 1, () → None
                                                          # 5 nA; clock stops, RAM and registers are kept
rtc.exit_data_retention()                                # DATA_RETEN = 0, OSCONZ = 0, () → None

rtc.write_ram(0, b'Periph')                              # Write RAM, (address: 0..63, data) → None
ram = rtc.read_ram(0, 6)                                 # Read RAM, (address, length) → bytes


def on_irq(status):
    print('interrupt status=0x{:02X}'.format(status))


rtc.on_interrupt(on_irq)                                 # Subscribe, (callback, int_pin=None) → None
                                                          # callback gets the Int_status_reg flags
rtc.enable_interrupt(SOURCE_ALARM1 | SOURCE_TIMER)       # Int_en bits + INTCN = 1, (source) → None
status = rtc.poll_interrupt()                            # Read and clear flags, () → int
rtc.disable_interrupt(SOURCE_ALARM1 | SOURCE_TIMER)      # Clear Int_en bits, (source) → None
rtc.off_interrupt()                                      # Unsubscribe, () → None

print('datetime', dt, 'revision', rev, 'osf', stopped, 'alarm1', alarm1, 'flag', flag)
print('flags 0x{:02X}'.format(flags), 'timer', count, 'ram', ram,
      'status 0x{:02X}'.format(status), 'osf bit', bool(status & STATUS_OSC_STOP))
