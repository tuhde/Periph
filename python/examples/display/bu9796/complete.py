"""Complete example for the BU9796 — exercise every method in the public API.

Constructs the Full driver, writes segments through the shadow RAM and raw
display data, then changes contrast, duty, frame frequency, inversion and
the all-pixel mode, reads both registers back, runs a software reset and
switches the display off.
"""

from machine import I2C, Pin
from periph.connection.i2c_micropython import I2CConnection
from periph.chips.display.bu9796 import BU9796Full, I2C_ADDRESS

i2c = I2C(0, sda=Pin(21), scl=Pin(22), freq=100_000)
connection = I2CConnection(i2c, I2C_ADDRESS)
lcd = BU9796Full(connection)                             # Create BU9796 Full driver, (connection)
                                                         # start sequence: reset, 80 Hz, EVR 0, 1/8 duty, RAM cleared, display on

lcd.set_segment(3, 5)                                    # Set one segment, (seg 0–14, com 0–7, on bool) → None
                                                         # updates the shadow RAM and writes that column
print('pixel 3/5:', lcd.get_pixel(3, 5))                 # Read shadow pixel, (seg 0–14, com 0–7) → bool
                                                         # no bus access
lcd.write_raw(0, bytes([0xFF, 0x81, 0x42]))              # Write display data, (address 0–14, data bytes) → None
                                                         # bit n = COMn; also copied into the shadow RAM
lcd.update()                                             # Write whole shadow RAM, () → None
                                                         # one transaction of 15 bytes
lcd.clear()                                              # Clear all segments, () → None
lcd.set_contrast(10)                                     # Set EVR, (evr 0–31) → None
                                                         # V0 = 0.75 × VLCD at EVR 10
lcd.set_duty(True)                                       # Set duty, (duty8 bool) → None
                                                         # True = 1/8 duty + 1/4 bias, False = 1/4 duty + 1/3 bias
lcd.set_frame_rate(71)                                   # Set frame frequency, (hz 80/71/64/50/233/197/160/122) → None
                                                         # DISCTL plus the MODESET 200 Hz-mode bit
lcd.set_inversion(True)                                  # Set drive waveform, (line bool) → None
                                                         # True = line inversion, False = frame inversion
lcd.all_pixels('on')                                     # All-pixel mode, (mode 'normal'/'on'/'off') → None
lcd.all_pixels('normal')                                 # All-pixel mode, (mode 'normal'/'on'/'off') → None
                                                         # back to showing the RAM
print('REG1: 0x{:02X}'.format(lcd.read_register(1)))     # Read register, (which 1–2) → int
print('REG2: 0x{:02X}'.format(lcd.read_register(2)))     # Read register, (which 1–2) → int
                                                         # REG2 bit 2 = display on
lcd.software_reset()                                     # Software reset, () → None
                                                         # display off, defaults restored, RAM kept
lcd.update()                                             # Write whole shadow RAM, () → None
lcd.display_on()                                         # Display on, () → None
                                                         # waits two frames before returning
lcd.display_off()                                        # Display off, () → None
print('done')
