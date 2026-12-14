# ST7565 complete example: a 128 x 64 monochrome LCD (EA DOGM128 or similar) on a Raspberry Pi Pico (MicroPython).
# Wiring: SI=GP19 (SPI0 MOSI), SCL=GP18 (SPI0 SCK), CS1B=GP17, A0=GP20, RSTB=GP21; VDD = 3V3.
# The ST7567 classes add set_n_line and set_high_power (ST7567A silicon only), shown commented out.
import time
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.st7565 import ST7565Full

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)                # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS1B pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create A0 (D/C) pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RSTB pin, (pin=21) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None)               # Create display connection, (spi, cs, dc, res, busy=None)

lcd = ST7565Full(connection)                                         # Create ST7565 driver, (connection, width=128, height=64, column_offset=4, bias=9,
                                                                     # regulation_ratio=6.5, contrast=22, booster=4, seg_reverse=False, com_reverse=True)

# Framebuffer drawing: everything is composed in RAM and sent with show().
lcd.clear()                                                          # Clear framebuffer, ()
                                                                     # zeroes every pixel of the framebuffer; the panel is unchanged until show()
lcd.fill(True)                                                       # Fill framebuffer, (on=True)
                                                                     # sets (or clears) every pixel
lcd.fill(False)                                                      # Fill framebuffer, (on=True)
lcd.draw_rect(0, 0, 128, 64)                                         # Draw rectangle, (x, y, w, h, on=True, fill=False)
                                                                     # one-pixel outline around the whole panel
lcd.draw_line(0, 0, 127, 63)                                         # Draw line, (x0, y0, x1, y1, on=True)
                                                                     # Bresenham line into the framebuffer
lcd.draw_rect(10, 10, 30, 20, True, True)                            # Draw rectangle, (x, y, w, h, on=True, fill=False)
                                                                     # filled rectangle
lcd.set_pixel(64, 32, True)                                          # Set pixel, (x, y, on=True)
lit = lcd.get_pixel(64, 32)                                          # Read framebuffer pixel, (x, y) → bool
                                                                     # reads the framebuffer, not the panel
icon = bytes((0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42))
lcd.blit(100, 16, icon)                                              # Copy bitmap, (x, y multiple of 8, columns, height_pages=1)
                                                                     # 8 columns, bit 0 = top pixel
lcd.show()                                                           # Send framebuffer to the display, ()
                                                                     # per page: page + column command, then 128 data bytes
time.sleep(2)
lcd.show_page(2)                                                     # Send one framebuffer page, (page 0..7)
                                                                     # cheaper partial update of 8 rows
lcd.write_icons(bytes(128))                                          # Write the icon line, (width bytes, bit 0 used)
                                                                     # RAM page 8; modules without an icon line show nothing

# Contrast: the ratio is the coarse control, the electronic volume the fine one.
lcd.set_contrast(30)                                                 # Set electronic volume, (value 0..63)
lcd.set_regulation_ratio(6.0)                                        # Set regulator resistor ratio, (ratio 3.0..6.5 step 0.5)
lcd.set_bias(7)                                                      # Set LCD bias, (7 or 9)
                                                                     # 1/7 bias, used by some modules
time.sleep(1)
lcd.set_bias(9)                                                      # Set LCD bias, (7 or 9)
lcd.set_regulation_ratio(6.5)                                        # Set regulator resistor ratio, (ratio 3.0..6.5 step 0.5)
lcd.set_contrast(22)                                                 # Set electronic volume, (value 0..63)
lcd.set_booster(4)                                                   # Set booster level, (4, 5 or 6)
                                                                     # on the ST7565R it must match the capacitor wiring
lcd.set_power(True, True, True)                                      # Power control, (booster, regulator, follower)
                                                                     # switch circuits off only with an external LCD supply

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
                                                                     # display off, all pixels on; allow 250 ms before removing power
time.sleep(1)
lcd.wake()                                                           # Leave power save, ()
                                                                     # display on and a 100 ms wait
lcd.refresh()                                                        # Refresh the controller, ()
                                                                     # software reset, every cached setting again, then the picture
lcd.send_command(0xE3)                                               # Send raw command stream, (*bytes)
                                                                     # NOP
# lcd.set_n_line(13)                                                 # N-line inversion, (lines 0..32) — ST7567A only
# lcd.set_high_power(True)                                           # High-power mode, (on) — ST7567A only
