# SSD1327 complete example: every SSD1327Full method on a 1.5" 128 x 128 16-gray OLED module over I2C (MicroPython, Raspberry Pi Pico; also CircuitPython / Linux via i2c_auto).
# Wiring: SDA=GP4, SCL=GP5 (I2C0), VCC = 3V3, panel supply VCC (8-18 V) on the module; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). For 4-wire SPI use SSD1327SpiFull with a DisplayConnection (no BUSY). Complete use: drawing, bitmaps, partial update, contrast, modes, flip, scroll and sleep.
import time
from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.ssd1327 import SSD1327Full

connection = I2CConnection(0x3C)                         # Create I2C connection, (addr=0x3C)
lcd = SSD1327Full(connection)                            # Create SSD1327 driver, (connection, width=128, height=128, remap=0x00)

lcd.clear()                                              # Clear framebuffer, (gray 0..15 = 0)
lcd.fill(3)                                              # Fill framebuffer, (gray 0..15 = 15)
lcd.set_pixel(64, 64, 15)                                # Set pixel, (x, y, gray 0..15 = 15)
print(lcd.get_pixel(64, 64))                             # Read framebuffer pixel, (x, y) -> gray 0..15
lcd.draw_line(0, 0, 127, 127, 15)                        # Draw line, (x0, y0, x1, y1, gray = 15)
lcd.draw_rect(10, 10, 50, 30, 12)                        # Draw rectangle outline, (x, y, w, h, gray = 15, fill = False)
lcd.draw_rect(70, 10, 50, 30, 8, True)                   # Draw filled rectangle, (x, y, w, h, gray = 15, fill = False)
lcd.blit(10, 60, bytes([0x3C, 0x42, 0x81, 0x81, 0x81, 0x81, 0x42, 0x3C]), 8, 8, 15)  # Copy 1-bpp bitmap, (x, y, data, w, h, gray = 15)
lcd.blit_gray(30, 60, bytes([0x10, 0x32, 0x54, 0x76]), 8, 1)   # Copy 4-bpp bitmap, (x, y, data, w, h)
lcd.show()                                               # Send framebuffer to the display, ()
lcd.draw_rect(100, 100, 20, 20, 15, True)
lcd.show_region(100, 100, 20, 20)                        # Send a window only, (x, y, w, h)

lcd.set_contrast(0x40)                                   # Set contrast, (value 0..255)
lcd.set_invert(True)                                     # Invert display, (on)
time.sleep(0.5)
lcd.set_invert(False)
lcd.set_all_on(1)                                        # Test modes, (mode 0 normal, 1 all GS15, 2 all GS0)
time.sleep(0.5)
lcd.set_all_on(0)
lcd.set_flip(True, False)                                # Mirror the picture, (horizontal, vertical)
time.sleep(0.5)
lcd.set_flip(False, False)
lcd.set_remap(0x00)                                      # Raw re-map byte, (value)
lcd.set_start_line(0)                                    # Display start line, (line 0..127)
lcd.set_display_offset(0)                                # Display offset, (offset 0..127)
lcd.set_multiplex(128)                                   # Multiplex ratio, (ratio 16..128)
lcd.set_clock(1, 0)                                      # Clock, (divide 1..16, osc 0..15)
lcd.set_phase_length(4, 7)                               # Phase length, (phase1 1..15, phase2 1..15)
lcd.set_second_precharge(False, 4)                       # Second pre-charge, (enable, period 1..15 = 4)
lcd.set_precharge_voltage(5)                             # Pre-charge voltage, (value 0..8)
lcd.set_vcomh(5)                                         # VCOMH level, (value 0..7)
lcd.set_gray_table([1, 2, 3, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 28])   # Gray table, (15 strictly increasing widths 1..63, or None)
lcd.set_gray_table(None)                                 # Linear gray table
lcd.set_vdd_regulator(True)                              # VDD regulator, (internal)
lcd.set_external_vsl(False)                              # External VSL, (external)
lcd.set_gpio(2)                                          # GPIO pins, (mode 0..3)
lcd.set_command_lock(False)                              # Command lock, (lock)
lcd.send_command(0x84)                                   # Raw command bytes, (*values)
lcd.set_display(True)                                    # Display on/off, (on)

lcd.set_scroll_horizontal(True, 0, 127, 0)               # Scroll setup, (right, start_row, end_row, interval 0..7, start_col = 0, end_col = 63)
lcd.scroll_start()                                       # Start scrolling, ()
time.sleep(3)
lcd.scroll_stop()                                        # Stop scrolling and rewrite the RAM, ()
lcd.sleep()                                              # Enter sleep, (deep = True)
time.sleep(1)
lcd.wake()                                               # Leave sleep, ()
