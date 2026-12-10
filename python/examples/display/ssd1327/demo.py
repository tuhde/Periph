# SSD1327 demo example: 1.5" 128 x 128 16-gray OLED module (SSD1327) over I2C (MicroPython, Raspberry Pi Pico; also CircuitPython / Linux via i2c_auto).
# Wiring: SDA=GP4, SCL=GP5 (I2C0), VCC = 3V3, panel supply VCC (8-18 V) on the module; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). For 4-wire SPI use SSD1327SpiFull with a DisplayConnection (no BUSY). Demo: 16 gray bars with a border and diagonal, a contrast fade, inverse flashes, a gamma gray table, hardware scroll and sleep.
import time
from periph.connection.i2c_auto import I2CConnection
from periph.chips.display.ssd1327 import SSD1327Full

connection = I2CConnection(0x3C)                         # Create I2C connection, (addr=0x3C)
lcd = SSD1327Full(connection)                            # Create SSD1327 driver, (connection, width=128, height=128, remap=0x00)

def draw_ramp():
    lcd.clear()                                          # Clear framebuffer, (gray 0..15 = 0)
    for g in range(16):
        lcd.draw_rect(g * 8, 0, 8, 128, g, True)         # Draw filled rectangle, (x, y, w, h, gray = 15, fill = False)
    lcd.draw_rect(0, 0, 128, 128, 15)                    # Draw rectangle outline, (x, y, w, h, gray = 15, fill = False)
    lcd.draw_line(0, 0, 127, 127, 8)                     # Draw line, (x0, y0, x1, y1, gray = 15)
    lcd.show()                                           # Send framebuffer to the display, ()

# --- 16 vertical gray bars ---
# Bar g has gray level g, so the ramp shows the whole linear gray-scale table.
draw_ramp()

# --- Fade the contrast down and back up ---
for v in list(range(255, -1, -5)) + list(range(0, 256, 5)):
    lcd.set_contrast(v)                                  # Set contrast, (value 0..255)
    time.sleep(0.02)

# --- Flash the inverse display twice ---
for i in range(2):
    lcd.set_invert(True)                                 # Invert display, (on)
    time.sleep(0.4)
    lcd.set_invert(False)                                # Invert display, (on)
    time.sleep(0.4)

# --- Gamma-corrected gray table ---
# Squared pulse widths make the dark bars darker; the framebuffer is redrawn unchanged.
lcd.set_gray_table([1 + (g * g) * 27 // 196 + g for g in range(1, 16)])   # Gray table, (15 strictly increasing widths 1..63, or None)
draw_ramp()
time.sleep(2)
lcd.set_gray_table(None)                                 # Gray table, (None = linear)
draw_ramp()

# --- Hardware horizontal scroll for five seconds ---
lcd.set_scroll_horizontal(True, 0, 127, 0)               # Scroll setup, (right, start_row, end_row, interval 0..7, start_col = 0, end_col = 63)
lcd.scroll_start()                                       # Start scrolling, ()
time.sleep(5)
lcd.scroll_stop()                                        # Stop scrolling and rewrite the RAM, ()

# --- Power down ---
# Deep sleep switches the display and the internal VDD regulator off; the RAM is kept.
lcd.sleep()                                              # Enter sleep, (deep = True)
