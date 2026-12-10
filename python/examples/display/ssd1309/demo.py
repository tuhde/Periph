# SSD1309 demo example: 0.96" 128 x 64 OLED module (SSD1309) over I2C (MicroPython, Raspberry Pi Pico; also CircuitPython / Linux via i2c_auto).
# Wiring: SDA=GP4, SCL=GP5 (I2C0), VCC = 3V3 (the SSD1309 has no charge pump: the module supplies the OLED panel voltage itself); address 0x3C (SA0 = low) or 0x3D (SA0 = high). Demo: a bouncing ball inside a border with partial page updates, a contrast fade, inverse flashes, hardware scroll and sleep.
import time
from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.ssd1309 import SSD1309Full

connection = I2CConnection(0x3C)                         # Create I2C connection, (addr=0x3C)
lcd = SSD1309Full(connection)                             # Create SSD1309 driver, (connection, width=128, height=64, external_vcc=True)

# --- Draw the border once ---
# A one-pixel border around the 128 x 64 panel; the ball bounces inside it.
lcd.clear()                                              # Clear framebuffer, ()
lcd.draw_rect(0, 0, 128, 64)                             # Draw rectangle, (x, y, w, h, on=True, fill=False)
lcd.show()                                               # Send framebuffer to the display, ()

# --- Bounce a 6 x 6 ball at about 20 frames per second ---
# The ball is erased and redrawn in the framebuffer, then the whole frame is sent with show().
bx, by, dx, dy = 20, 12, 3, 2
for frame in range(200):
    lcd.draw_rect(bx, by, 6, 6, False, True)             # Draw rectangle, (x, y, w, h, on=True, fill=False)
    bx += dx
    by += dy
    if bx < 2 or bx > 120:
        dx = -dx
        bx += 2 * dx
    if by < 2 or by > 56:
        dy = -dy
        by += 2 * dy
    lcd.draw_rect(bx, by, 6, 6, True, True)              # Draw rectangle, (x, y, w, h, on=True, fill=False)
    lcd.show()                                           # Send framebuffer to the display, ()
    time.sleep(0.05)

# --- Fade the contrast down and back up ---
# 255 -> 0 -> 255 in steps of 5 shows the full range of the segment drive current.
for v in list(range(255, -1, -5)) + list(range(0, 256, 5)):
    lcd.set_contrast(v)                                  # Set contrast, (value 0..255)
    time.sleep(0.02)

# --- Flash the inverse display twice ---
for i in range(2):
    lcd.set_invert(True)                                 # Invert display, (on)
    time.sleep(0.4)
    lcd.set_invert(False)                                # Invert display, (on)
    time.sleep(0.4)

# --- Hardware scroll ---
# The scroll engine moves all eight pages right in the controller without re-sending any data;
# RAM access is prohibited while it runs, so stop it before the next show().
lcd.set_scroll_horizontal(True, 0, 7, 7)                 # Set horizontal scroll, (right, start_page, end_page, interval 0..7)
lcd.scroll_start()                                       # Start scrolling, ()
time.sleep(5)
lcd.scroll_stop()                                        # Stop scrolling, ()

# A diagonal scroll moves one row vertically per step in addition.
lcd.set_scroll_vertical(True, 0, 7, 7, 1)                # Set diagonal scroll, (right, start_page, end_page, interval 0..7, rows 1..63)
lcd.scroll_start()                                       # Start scrolling, ()
time.sleep(5)
lcd.scroll_stop()                                        # Stop scrolling, ()

# --- Content-scroll marquee ---
# scroll_content moves the RAM content of the window (pages 2..5, columns 8..120) one column per call;
# the bars are drawn once, the chip does the marching. The incoming column would be written at the edge by the caller.
lcd.clear()                                              # Clear framebuffer, ()
lcd.draw_rect(0, 0, 128, 64)                             # Draw rectangle, (x, y, w, h, on=True, fill=False)
lcd.draw_rect(24, 16, 12, 32, True, True)                # Draw rectangle, (x, y, w, h, on=True, fill=False)
lcd.draw_rect(56, 16, 12, 32, True, True)                # Draw rectangle, (x, y, w, h, on=True, fill=False)
lcd.draw_rect(88, 16, 12, 32, True, True)                # Draw rectangle, (x, y, w, h, on=True, fill=False)
lcd.show()                                               # Send framebuffer to the display, ()
for i in range(40):
    lcd.scroll_content(False, 2, 5, 8, 120)              # Scroll RAM content one column, (right, start_page, end_page, start_col, end_col)
    time.sleep(0.05)

# --- Power down ---
# Sleep turns the display off; RAM and registers are kept.
lcd.sleep()                                              # Enter sleep, ()
