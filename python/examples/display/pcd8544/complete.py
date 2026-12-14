# PCD8544 complete example: an 84 x 48 Nokia 5110 LCD module on a Raspberry Pi Pico (MicroPython).
# Wiring: DIN=GP19 (SPI0 MOSI), CLK=GP18 (SPI0 SCK), CE=GP17, DC=GP20, RST=GP21; VCC = 3V3.
# Contrast troubleshooting: a blank screen usually means VOP is too low, a solid black one too high;
# adjust contrast first, then bias (many Nokia modules use bias 4).
import time
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.pcd8544 import PCD8544Full

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)                # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create SCE (CE) pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES pin, (pin=21) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None)               # Create display connection, (spi, cs, dc, res, busy=None)

lcd = PCD8544Full(connection)                                        # Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7,
                                                                     # temp_coefficient=0 0..3); blank screen → raise contrast, black → lower it

# Framebuffer drawing: everything is composed in RAM and sent with show().
lcd.clear()                                                          # Clear framebuffer, ()
                                                                     # zeroes every pixel of the framebuffer; the panel is unchanged until show()
lcd.fill(True)                                                       # Fill framebuffer, (on=True)
                                                                     # sets (or clears) every pixel
lcd.fill(False)                                                      # Fill framebuffer, (on=True)
lcd.draw_rect(0, 0, 84, 48)                                          # Draw rectangle, (x, y, w, h, on=True, fill=False)
                                                                     # one-pixel outline around the whole panel
lcd.draw_line(0, 0, 83, 47)                                          # Draw line, (x0, y0, x1, y1, on=True)
                                                                     # Bresenham line into the framebuffer
lcd.draw_rect(6, 6, 20, 14, True, True)                              # Draw rectangle, (x, y, w, h, on=True, fill=False)
                                                                     # filled rectangle
lcd.set_pixel(42, 24, True)                                          # Set pixel, (x, y, on=True)
lit = lcd.get_pixel(42, 24)                                          # Read framebuffer pixel, (x, y) → bool
                                                                     # reads the framebuffer, not the panel
icon = bytes((0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42))
lcd.blit(60, 16, icon)                                               # Copy bitmap, (x, y multiple of 8, columns, height_pages=1)
                                                                     # 8 columns, bit 0 = top pixel
lcd.show()                                                           # Send framebuffer to the display, ()
                                                                     # address (0, 0), then 504 data bytes
time.sleep(2)
lcd.show_page(2)                                                     # Send one framebuffer bank, (page 0..5)
                                                                     # cheaper partial update of 8 rows

# LCD drive: contrast (VOP) first, bias second.
lcd.set_contrast(70)                                                 # Set LCD voltage VOP, (value 0..90)
                                                                     # VLCD = 3.06 V + VOP * 0.06 V; 0 switches the generator off
time.sleep(1)
lcd.set_contrast(60)                                                 # Set LCD voltage VOP, (value 0..90)
lcd.set_bias(4)                                                      # Set bias system, (bias 0..7)
                                                                     # 1/(11 - bias); 4 suits many Nokia modules
time.sleep(1)
lcd.set_bias(3)                                                      # Set bias system, (bias 0..7)
lcd.set_temp_coefficient(2)                                          # Set VLCD temperature coefficient, (tc 0..3)
                                                                     # about 1, 9, 17, 24 mV/K
lcd.set_temp_coefficient(0)                                          # Set VLCD temperature coefficient, (tc 0..3)

# Display modes.
lcd.set_invert(True)                                                 # Invert display, (on)
                                                                     # RAM is unchanged
time.sleep(1)
lcd.set_invert(False)                                                # Invert display, (on)
lcd.set_all_on(True)                                                 # Force all segments on, (on)
                                                                     # RAM is kept
time.sleep(1)
lcd.set_all_on(False)                                                # Force all segments on, (on)
lcd.set_display(False)                                               # Display on/off, (on)
                                                                     # off blanks the panel; RAM and settings are kept
time.sleep(1)
lcd.set_display(True)                                                # Display on/off, (on)

# Power, maintenance and raw commands.
lcd.sleep()                                                          # Enter power-down, ()
                                                                     # blanks, zeroes the display RAM, keeps the framebuffer
time.sleep(1)
lcd.wake()                                                           # Leave power-down, ()
                                                                     # rewrites the RAM from the framebuffer
lcd.refresh()                                                        # Reset and restore the controller, ()
                                                                     # hardware reset, every cached setting, the picture
lcd.send_command(0x00)                                               # Send raw command bytes, (*bytes)
                                                                     # NOP; leave the basic instruction set selected
