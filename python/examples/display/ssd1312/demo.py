# SSD1312 demo example: 0.96" 128 x 64 OLED module (SSD1312) over I2C (MicroPython, Raspberry Pi Pico; also CircuitPython / Linux via i2c_auto).
# Wiring: SDA=GP4, SCL=GP5 (I2C0), VCC = 3V3 (the module generates the OLED supply with the SSD1312 charge pump); address 0x3C (SA0 = low) or 0x3D (SA0 = high). Demo: a bouncing ball inside a border with partial page updates, a contrast fade, inverse flashes and sleep.
import time
from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.ssd1312 import SSD1312Full

connection = I2CConnection(0x3C)                         # Create I2C connection, (addr=0x3C)
lcd = SSD1312Full(connection)                             # Create SSD1312 driver, (connection, width=128, height=64, external_vcc=False, internal_iref=False)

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
# 255 -> 1 -> 255 in steps of 5 shows the full range of the segment drive current.
for v in list(range(255, 0, -5)) + list(range(1, 256, 5)):
    lcd.set_contrast(v)                                  # Set contrast, (value 1..255)
    time.sleep(0.02)

# --- Flash the inverse display twice ---
for i in range(2):
    lcd.set_invert(True)                                 # Invert display, (on)
    time.sleep(0.4)
    lcd.set_invert(False)                                # Invert display, (on)
    time.sleep(0.4)

# --- Raise the charge pump to 8.0 V ---
# The pump voltage is changed with the display off, then the display is switched on for two seconds.
lcd.set_display(False)                                   # Display on/off, (on)
lcd.set_charge_pump(True, 8.0)                           # Set charge pump, (enabled, voltage 7.5|8.0|9.0|10.0)
                                                         # 0x8D 0x52 = 8.0 V; takes effect with the display on
lcd.set_display(True)                                    # Display on/off, (on)
time.sleep(2)

# --- Power down ---
# Sleep turns the display off; RAM and registers are kept.
lcd.sleep()                                              # Enter sleep, ()
