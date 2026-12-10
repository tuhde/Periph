# SSD1351 complete example: every Full method on a Waveshare 1.5inch RGB OLED (MicroPython, Raspberry Pi Pico).
# Wiring: DIN=GP19 (SPI0 MOSI), CLK=GP18 (SPI0 SCK), CS=GP17, DC=GP20, RST=GP21 (no BUSY line).
import time
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.ssd1351 import SSD1351Full

spi = SPI(0, baudrate=8_000_000, polarity=0, phase=0)               # Create SPI bus, (id=0, baud=8 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None)               # Create display connection, (spi, cs, dc, res, busy=None)

oled = SSD1351Full(connection)                                       # Create SSD1351 driver, (connection, width=128, height=128, remap=0x44)

oled.clear(oled.BLACK)                                               # Fill framebuffer, (color=BLACK)
                                                                     # sets every pixel; the display is unchanged until show()
oled.fill(oled.BLUE)                                                 # Fill framebuffer, (color)
oled.draw_rect(0, 0, 128, 128, oled.WHITE)                           # Rectangle outline, (x, y, w, h, color=WHITE, fill=False)
                                                                     # outline into the framebuffer
oled.draw_rect(8, 8, 40, 30, oled.RED, True)                         # Filled rectangle, (x, y, w, h, color=WHITE, fill=False)
oled.draw_line(0, 0, 127, 127, oled.GREEN)                           # Software line, (x0, y0, x1, y1, color=WHITE)
                                                                     # Bresenham diagonal; the chip has no drawing engine
oled.draw_line(0, 127, 127, 0, oled.CYAN)                            # Software line, (x0, y0, x1, y1, color=WHITE)
sprite = bytearray()
for i in range(64):
    c = oled.YELLOW if ((i // 8) + (i % 8)) & 1 else oled.MAGENTA
    sprite.append(c >> 8)
    sprite.append(c & 0xFF)
oled.blit(90, 10, sprite, 8, 8)                                      # Copy RGB565 bitmap, (x, y, data, w, h)
                                                                     # two bytes per pixel, high byte first
oled.set_pixel(64, 64, oled.WHITE)                                   # Set one pixel, (x, y, color=WHITE)
print(hex(oled.get_pixel(64, 64)))                                   # Read framebuffer pixel, (x, y) → int RGB565
oled.show()                                                          # Send framebuffer, () → None
                                                                     # windows 0..127 x 0..127 then one 0x5C write of 32768 bytes
time.sleep(2)

oled.fill(oled.BLACK)                                                # Fill framebuffer, (color)
oled.draw_rect(40, 40, 48, 48, oled.WHITE, True)                     # Filled rectangle, (x, y, w, h, color=WHITE, fill=False)
oled.show_region(32, 32, 64, 64)                                     # Send region, (x, y, w, h)
                                                                     # only the rows of the window are transferred
time.sleep(2)

oled.set_display_mode(oled.MODE_INVERSE)                             # Display mode, (mode)
time.sleep(1.5)
oled.set_display_mode(oled.MODE_ON)                                  # Display mode, (mode)
time.sleep(1)
oled.set_display_mode(oled.MODE_OFF)                                 # Display mode, (mode)
time.sleep(1)
oled.set_display_mode(oled.MODE_NORMAL)                              # Display mode, (mode)

oled.set_contrast(0x30, 0x30, 0x30)                                  # Channel contrast, (a, b, c) 0..255
time.sleep(1)
oled.set_contrast(0x8A, 0x51, 0x8A)                                  # Channel contrast, (a, b, c) 0..255
oled.set_master_contrast(4)                                          # Master contrast, (n 1..16) n/16
time.sleep(1)
oled.set_master_contrast(16)                                         # Master contrast, (n 1..16) n/16

oled.set_flip(True, False)                                           # Mirror, (horizontal, vertical)
oled.show()                                                          # Send framebuffer, () → None
time.sleep(1.5)
oled.set_flip(False, False)                                          # Mirror, (horizontal, vertical)
oled.set_color_order(False)                                          # Colour sequence, (bgr)
oled.show()                                                          # Send framebuffer, () → None
time.sleep(1.5)
oled.set_color_order(True)                                           # Colour sequence, (bgr)
oled.set_start_line(32)                                              # RAM row shown at COM0, (line 0..127)
time.sleep(1)
oled.set_start_line(0)                                               # RAM row shown at COM0, (line 0..127)
oled.set_display_offset(0)                                           # Vertical COM shift, (offset 0..127)
oled.set_multiplex(128)                                              # Multiplex ratio, (ratio 16..128)
oled.set_clock(0, 15)                                                # Clock, (divide_code 0..10, osc 0..15)
oled.set_phase_length(2, 8)                                          # Phase lengths, (phase1, phase2)
oled.set_second_precharge(8)                                         # Second pre-charge, (period 1..15)
oled.set_precharge_voltage(0x17)                                     # Pre-charge voltage, (value 0..31)
oled.set_vcomh(5)                                                    # VCOMH, (value 0..7)
oled.set_gray_table()                                                # Linear gray table, (settings=None)
oled.set_vsl(False)                                                  # VSL source, (internal)
oled.set_vdd_regulator(True)                                         # VDD regulator, (internal)
oled.set_gpio(0, 0)                                                  # GPIO modes, (gpio0, gpio1)
oled.set_command_lock(False)                                         # Command lock, (lock)

oled.scroll_horizontal(True, 1, 0, 128, 1)                           # Scroll setup, (right, columns, start_row, rows, interval 1..3)
oled.scroll_start()                                                  # Start scrolling, ()
time.sleep(4)
oled.scroll_stop()                                                   # Stop scrolling and redraw RAM, ()

oled.sleep()                                                         # Sleep, (deep=False)
time.sleep(1)
oled.wake()                                                          # Wake, ()
oled.send_command(0xA6)                                              # Raw command, (command, params=b'')
oled.display_off()                                                   # Display off, ()
