"""Complete example for the BQ32000 — exercise every method in the public API.

Constructs the Full driver, sets and reads the calendar clock, handles the
oscillator-fail flag and STOP bit, the century bits, the ppm calibration,
the IRQ level and calibration test signal, the trickle charger and raw
register access.
"""

from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.rtc.bq32000 import BQ32000Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=400_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
rtc = BQ32000Full(connection)                            # Create BQ32000 Full driver, (connection)
                                                         # reads the clock registers once, no writes

rtc.set_datetime(2026, 11, 28, 6, 14, 30, 0)             # Write calendar clock, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → None
                                                         # one 7-byte write; STOP = 0, OF = 0, century off
dt = rtc.get_datetime()                                  # Read calendar clock, () → (year, month, day, weekday, hour, minute, second)
                                                         # decodes the seven BCD registers 0x00–0x06
failed = rtc.oscillator_failed()                         # Query oscillator-fail flag, () → bool
                                                         # True after the first power-up or a crystal dropout
rtc.clear_oscillator_fail()                              # Clear oscillator-fail flag, () → None
                                                         # read-modify-write of MINUTES bit 7
rtc.stop_oscillator()                                    # Stop the oscillator, () → None
                                                         # STOP = 1, the clock no longer advances
rtc.start_oscillator()                                   # Start the oscillator, () → None
                                                         # STOP = 0; 1 then 0 force-starts a fresh chip

rtc.set_century(True, 0)                                 # Write century bits, (enable, century=0) → None
                                                         # CENT toggles when the year rolls 99 → 00
century = rtc.get_century()                              # Read century bits, () → (enabled, century_bit)

rtc.set_calibration(12.2)                                # Set calibration, (ppm −126.5…+63.5) → None
                                                         # nearest step: CAL = 6, S = 0 → +12.21 ppm (slows the RTC)
ppm = rtc.get_calibration()                              # Read calibration, () → float ppm

rtc.set_calibration_output(1)                            # Output test signal on IRQ, (hz 512|1|None) → None
                                                         # 1 Hz includes the ppm adjustment (SF key sequence for FTF)
rtc.set_calibration_output(None)                         # Turn the test signal off, (None) → None
rtc.set_irq(True)                                        # Drive IRQ as a level, (level) → None
                                                         # FT = 0, OUT = 1: open drain released (pull-up to VCC)

rtc.enable_trickle_charge(fet_bypass=False)              # Enable trickle charger, (fet_bypass=False) → None
                                                         # supercap only — never with a primary coin cell
rtc.disable_trickle_charge()                             # Disable trickle charger, () → None
                                                         # TCHE = 0xA, TCH2 = 0, TCFE = 0

cfg1 = rtc.read_register(0x07)                           # Read raw register, (reg 0x00–0x09) → int
rtc.write_register(0x07, cfg1)                           # Write raw register, (reg 0x00–0x09, value) → None
                                                         # reserved bits of 0x08/0x09 are preserved

print(dt, 'oscillator_failed={}'.format(failed))
print('century', century, 'calibration {:.2f} ppm'.format(ppm), 'CAL_CFG1=0x{:02X}'.format(cfg1))
