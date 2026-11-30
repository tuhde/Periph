"""Complete example for the MCP7940N — exercise every method in the public API.

Constructs the Full driver, sets and reads the clock, controls the
oscillator and the battery input, reads the power-fail time-stamps,
programs both alarms, drives the MFP (square wave, output level), sets the
trimming and the clock source, uses the SRAM and subscribes to interrupts.
"""

from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.mcp7940n import MCP7940NFull, I2C_ADDRESS, SOURCE_ALARM0, SOURCE_ALARM1

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = MCP7940NFull(connection)                           # Create MCP7940N Full driver, (connection)
                                                          # reads RTCSEC/RTCWKDAY once; no writes

failed = rtc.power_failed()                              # Read PWRFAIL, () → bool
stamps = rtc.read_power_fail_times()                     # Read time-stamps, () → {'power_down': (month, day, hour, minute), 'power_up': (...)}
rtc.clear_power_fail()                                   # PWRFAIL = 0, () → None
                                                          # also resets the time-stamps

rtc.set_datetime(2027, 1, 1, 5, 12, 0, 0)               # Write date/time, (year, month, day, weekday, hour, minute, second) → None
                                                          # 24-hour mode, ST = 1; weekday 0 = Sunday; clears PWRFAIL
dt = rtc.get_datetime()                                  # Read date/time, () → (year, month, day, weekday, hour, minute, second)
leap = rtc.is_leap_year()                                # Read LPYR, () → bool

rtc.enable_battery(True)                                 # VBATEN, (on) → None
                                                          # without it the clock stops when VCC fails
rtc.stop_oscillator()                                    # ST = 0, () → None
rtc.start_oscillator()                                   # ST = 1, () → None
running = rtc.oscillator_running()                       # Read OSCRUN, () → bool

rtc.set_alarm(0, second=30, minute=0, hour=12, weekday=5, date=1, month=1)  # Program alarm, (index, second, minute, hour, weekday, date, month, match='all', active_high=False) → None
                                                          # clears ALMxIF and sets ALMxEN; fields of match are required
rtc.set_alarm(1, minute=15, match='minutes', active_high=True)  # match: seconds/minutes/hours/weekday/date/all
                                                          # ALMPOL is shared by both alarms
alarm0 = rtc.get_alarm(0)                                # Decode alarm, (index) → dict
flag = rtc.alarm_flag(0)                                 # Read ALMxIF, (index) → bool
rtc.clear_alarm_flag(0)                                  # ALMxIF = 0, (index) → None
rtc.disable_alarm(1)                                     # ALMxEN = 0, (index) → None

rtc.set_square_wave(1)                                   # MFP square wave, (frequency_hz: 1/4096/8192/32768/64/None) → None
                                                          # clears both alarm enables; 64 = coarse-trim output
rtc.set_square_wave(None)                                # SQWEN = 0
rtc.disable_alarm(0)
rtc.set_output(True)                                     # MFP general-purpose output, (level) → None
                                                          # only with SQWEN = 0 and both alarms off

rtc.set_trim(10.0)                                       # Digital trim, (ppm, coarse=False) → None
                                                          # ≈ 1.017 ppm per step, ±129 ppm; positive = add clocks
trim = rtc.get_trim()                                    # Read trim, () → float ppm
rtc.use_external_clock(False)                            # EXTOSC, (on) → None

rtc.write_sram(0, b'Periph')                             # Write SRAM, (address: 0..63, data) → None
sram = rtc.read_sram(0, 6)                               # Read SRAM, (address, length) → bytes


def on_irq(flags):
    print('alarm flags=0x{:02X}'.format(flags))


rtc.on_interrupt(on_irq)                                 # Subscribe, (callback, int_pin=None) → None
                                                          # MFP edge per ALMPOL, else 1 s polling on Linux
rtc.enable_interrupt(SOURCE_ALARM0 | SOURCE_ALARM1)      # ALMxEN = 1, SQWEN = 0, (source) → None
flags = rtc.poll_interrupt()                             # Read and clear alarm flags, () → int
rtc.disable_interrupt(SOURCE_ALARM0 | SOURCE_ALARM1)     # ALMxEN = 0, (source) → None
rtc.off_interrupt()                                      # Unsubscribe, () → None

print('power failed', failed, stamps)
print('datetime', dt, 'leap', leap, 'running', running, 'alarm0', alarm0, 'flag', flag)
print('trim {:.2f} ppm'.format(trim), 'sram', sram, 'flags 0x{:02X}'.format(flags))
