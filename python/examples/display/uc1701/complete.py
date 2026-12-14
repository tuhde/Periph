# UC1701 complete example: a 102 x 64 monochrome LCD (EA DOGS102) on a Raspberry Pi Pico (MicroPython).
# Wiring: SDA=GP19 (SPI0 MOSI), SCK=GP18 (SPI0 SCK), CS0=GP17, CD=GP20, RST=GP21; VDD2/3 = 3V3.
# The NT7534 classes take the same calls, plus set_n_line in place of set_temp_compensation (shown commented out).
import time
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.uc1701 import UC1701Full

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)                # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create CD (A0) pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RST pin, (pin=21) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None)               # Create display connection, (spi, cs, dc, res, busy=None)

lcd = UC1701Full(connection)                                         # Create UC1701 driver, (connection, width=102, height=64, column_offset=30, bias=9,
                                                                     # resistor_ratio=7, contrast=16, seg_reverse=True, com_reverse=False)
# lcd = NT7534Full(connection)                                       # Create NT7534 driver, (connection, width=128, height=64, column_offset=0, bias=9,
                                                                     # resistor_ratio=4, contrast=32, seg_reverse=False, com_reverse=True)

# Framebuffer drawing: everything is composed in RAM and sent with show().
lcd.clear()                                                          # Clear framebuffer, ()
                                                                     # zeroes every pixel of the framebuffer; the panel is unchanged until show()
lcd.fill(True)                                                       # Fill framebuffer, (on=True)
                                                                     # sets (or clears) every pixel
lcd.fill(False)                                                      # Fill framebuffer, (on=True)
lcd.draw_rect(0, 0, 102, 64)                                         # Draw rectangle, (x, y, w, h, on=True, fill=False)
                                                                     # one-pixel outline around the whole panel
lcd.draw_line(0, 0, 101, 63)                                         # Draw line, (x0, y0, x1, y1, on=True)
                                                                     # Bresenham line into the framebuffer
lcd.draw_rect(10, 10, 30, 20, True, True)                            # Draw rectangle, (x, y, w, h, on=True, fill=False)
                                                                     # filled rectangle
lcd.set_pixel(51, 32, True)                                          # Set pixel, (x, y, on=True)
lit = lcd.get_pixel(51, 32)                                          # Read framebuffer pixel, (x, y) → bool
                                                                     # reads the framebuffer, not the panel
icon = bytes((0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42))
lcd.blit(80, 16, icon)                                               # Copy bitmap, (x, y multiple of 8, columns, height_pages=1)
                                                                     # 8 columns, bit 0 = top pixel
lcd.show()                                                           # Send framebuffer to the display, ()
                                                                     # per page: page + column command, then 102 data bytes
time.sleep(2)
lcd.show_page(2)                                                     # Send one framebuffer page, (page 0..7)
                                                                     # cheaper partial update of 8 rows
lcd.write_icons(bytes(102))                                          # Write the icon line, (width bytes, bit 0 used)
                                                                     # RAM page 8; modules without an icon line show nothing

# Contrast: the ratio is the coarse control, the electronic volume the fine one. At ratios 5..7
# the volume is limited to 62, 48 and 37 to keep the LCD voltage under 11.5 V.
lcd.set_contrast(24)                                                 # Set electronic volume, (value 0..63)
lcd.set_resistor_ratio(6)                                            # Set regulator resistor ratio, (ratio code 0..7)
lcd.set_bias(7)                                                      # Set LCD bias, (7 or 9)
                                                                     # 1/7 bias, used by some modules
time.sleep(1)
lcd.set_bias(9)                                                      # Set LCD bias, (7 or 9)
lcd.set_resistor_ratio(7)                                            # Set regulator resistor ratio, (ratio code 0..7)
lcd.set_contrast(16)                                                 # Set electronic volume, (value 0..63)
lcd.set_temp_compensation(-0.05)                                     # Set temperature compensation, (-0.05 or -0.11 %/°C)
                                                                     # UC1701 only
lcd.set_temp_compensation(-0.11)                                     # Set temperature compensation, (-0.05 or -0.11 %/°C)
lcd.set_power(True, True, True)                                      # Power control, (booster, regulator, follower)
                                                                     # switch circuits off only with an external LCD supply
# lcd.set_n_line(13)                                                 # N-line inversion, (lines 0..32) — NT7534 only

# Display modes and orientation.
lcd.set_invert(True)                                                 # Invert display, (on)
                                                                     # RAM 0 = pixel on; RAM is unchanged
time.sleep(1)
lcd.set_invert(False)                                                # Invert display, (on)
lcd.set_all_on(True)                                                 # Force all pixels on, (on)
                                                                     # RAM is kept
time.sleep(1)
lcd.set_all_on(False)                                                # Force all pixels on, (on)
lcd.set_flip(True, True)                                             # Mirror display, (horizontal, vertical)
                                                                     # relative to the constructor orientation; rewrites the picture
time.sleep(1.5)
lcd.set_flip(False, False)                                           # Mirror display, (horizontal, vertical)
for line in range(0, 64, 2):
    lcd.set_start_line(line)                                         # Scroll the image up, (line 0..63)
                                                                     # RAM line shown at COM0; the image wraps around
    time.sleep(0.05)
lcd.set_start_line(0)                                                # Scroll the image up, (line 0..63)

# Power, maintenance and raw commands.
lcd.set_display(False)                                               # Display on/off, (on)
                                                                     # RAM and settings are kept
time.sleep(1)
lcd.set_display(True)                                                # Display on/off, (on)
lcd.sleep()                                                          # Enter power save, ()
                                                                     # display off, all pixels on
time.sleep(1)
lcd.wake()                                                           # Leave power save, ()
                                                                     # display on and a 100 ms wait
lcd.refresh()                                                        # Refresh the controller, ()
                                                                     # software reset, 10 ms, every cached setting again, then the picture
lcd.send_command(0xE3)                                               # Send raw command stream, (*bytes)
                                                                     # NOP
# lcd.send_command(0xE2)                                             # Before cutting power: software reset discharges the LCD capacitors
