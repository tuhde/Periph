# SH1107 complete example: 1.5" 128 x 128 OLED module (SH1107) over I2C (MicroPython, Raspberry Pi Pico; also CircuitPython / Linux via i2c_auto).
# Wiring: SDA=GP4, SCL=GP5 (I2C0), VCC = 3V3 (module with on-board charge pump); address 0x3C (SA0 = VSS) or 0x3D (SA0 = VDD1). Complete: every Full method - drawing, contrast, invert, flip, scroll, drive tuning, reads, sleep.
import time
from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.sh1107 import SH1107Full

connection = I2CConnection(0x3C)                         # Create I2C connection, (addr=0x3C)
lcd = SH1107Full(connection)                             # Create SH1107 driver, (connection, width=128, height=128, internal_dcdc=True)

# Framebuffer drawing: everything is composed in RAM and sent with show().
lcd.clear()                                              # Clear framebuffer, ()
                                                         # zeroes every pixel of the framebuffer; the panel is unchanged until show()
lcd.fill(True)                                           # Fill framebuffer, (on=True)
                                                         # sets (or clears) every pixel
lcd.fill(False)                                          # Fill framebuffer, (on=True)
lcd.draw_rect(0, 0, 128, 128)                            # Draw rectangle, (x, y, w, h, on=True, fill=False)
                                                         # one-pixel outline around the whole panel
lcd.draw_line(0, 0, 127, 63)                             # Draw line, (x0, y0, x1, y1, on=True)
                                                         # Bresenham line into the framebuffer
lcd.draw_line(0, 63, 127, 0)                             # Draw line, (x0, y0, x1, y1, on=True)
lcd.draw_rect(10, 10, 30, 20, True, True)                # Draw rectangle, (x, y, w, h, on=True, fill=False)
                                                         # filled rectangle
lcd.draw_rect(18, 16, 14, 8, False, True)                # Draw rectangle, (x, y, w, h, on=True, fill=False)
                                                         # on=False clears pixels: a hole in the filled rectangle
lcd.set_pixel(64, 32, True)                              # Set pixel, (x, y, on=True)
lit = lcd.get_pixel(64, 32)                              # Read framebuffer pixel, (x, y) → bool
                                                         # reads the framebuffer, not the panel
icon = bytes((0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42, 0x3C, 0x00, 0x7E, 0x81, 0x81, 0x81, 0x7E, 0x00))
lcd.blit(100, 16, icon, 2)                               # Copy bitmap, (x, y multiple of 8, columns, height_pages=1)
                                                         # two page rows of 8 columns, bit 0 = top pixel
lcd.show()                                               # Send framebuffer to the display, ()
                                                         # per page: page + column command, then 128 data bytes in 31-byte chunks
time.sleep(2)
lcd.show_page(2)                                         # Send one framebuffer page, (page 0..15)
                                                         # cheaper partial update of 8 rows

# Contrast and display modes.
lcd.set_contrast(0x20)                                   # Set contrast, (value 0..255)
                                                         # segment drive current; reset value is 0x80
time.sleep(1)
lcd.set_contrast(0x80)                                   # Set contrast, (value 0..255)
lcd.set_invert(True)                                     # Invert display, (on)
                                                         # RAM 0 = pixel on; RAM is unchanged
time.sleep(1)
lcd.set_invert(False)                                    # Invert display, (on)
lcd.set_all_on(True)                                     # Force all pixels on, (on)
                                                         # test mode, RAM is kept
time.sleep(1)
lcd.set_all_on(False)                                    # Force all pixels on, (on)
lcd.set_flip(True, True)                                 # Mirror display, (horizontal, vertical)
                                                         # segment re-map and COM scan direction; framebuffer unchanged
time.sleep(1.5)
lcd.set_flip(False, False)                               # Mirror display, (horizontal, vertical)

# Hardware vertical scroll and drive tuning.
for line in range(0, 128, 2):
    lcd.set_start_line(line)                             # Scroll the image up, (line 0..127)
                                                         # RAM line shown at COM0; the image wraps around
    time.sleep(0.03)
lcd.set_start_line(0)                                    # Scroll the image up, (line 0..127)
lcd.set_display_offset(0)                                # Set COM offset, (offset 0..127)
                                                         # shifts the COM mapping
lcd.set_multiplex(128)                                   # Set multiplex ratio, (ratio 1..128)
                                                         # number of driven rows
lcd.set_clock(1, 5)                                      # Set clock, (divide 1..16, osc 0..15)
                                                         # divide ratio 1 at the nominal oscillator frequency
lcd.set_precharge(2, 2)                                  # Set pre-charge, (precharge 0..15, discharge 1..15)
                                                         # pre-charge and discharge periods in display clocks
lcd.set_vcom_deselect(0x35)                              # Set VCOM deselect level, (value 0..255)
lcd.set_addressing_mode('vertical')                      # Set addressing mode, (mode 'page'|'vertical')
                                                         # show() then writes column by column
lcd.show()                                               # Send framebuffer to the display, ()
lcd.set_addressing_mode('page')                          # Set addressing mode, (mode 'page'|'vertical')

# Reads (I2C only) and raw commands.
status = lcd.read_status()                               # Read status, () → int
                                                         # bit 7 BUSY, bit 6 = 1 when the display is off, bits 5..0 = chip ID 0x07
ram = lcd.read_page(0, 0, 8)                             # Read display RAM, (page 0..15, column, n) → bytes
                                                         # sets the address and discards the dummy byte
lcd.send_command(0xE3)                                   # Send raw command stream, (*bytes)
                                                         # NOP

# Power.
lcd.set_display(False)                                   # Display on/off, (on)
                                                         # RAM and settings are kept
time.sleep(1)
lcd.set_display(True)                                    # Display on/off, (on)
lcd.sleep()                                              # Enter sleep, ()
                                                         # display off; the DC-DC stops
time.sleep(1)
lcd.wake()                                               # Leave sleep, ()
                                                         # display on and a 100 ms wait for VPP
lcd.set_dcdc(True, 0)                                    # Switch the internal DC-DC, (on, freq=0)
                                                         # issue while the display is off; freq 0..7 sets the switching frequency; False selects an external VPP
