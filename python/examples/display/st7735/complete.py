# ST7735 complete example: every Full method on a 1.8" 128x160 TFT module (MicroPython, Raspberry Pi Pico).
# Wiring: SDA=GP19 (SPI0 MOSI), SCL=GP18 (SPI0 SCK), CS=GP17, DC=GP20, RES=GP21, BL=GP22.
import time
from array import array
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.st7735 import ST7735Full

spi = SPI(0, baudrate=15_000_000, polarity=0, phase=0)              # Create SPI bus, (id=0, baud=15 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
bl = MicroPythonOutputPin(22)                                        # Create backlight pin, (pin=22) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None, bl=bl)        # Create display connection, (spi, cs, dc, res, busy=None, bl=None)

tft = ST7735Full(connection, ST7735Full.GREEN_128X160)               # Create ST7735 driver, (connection, panel=GREEN_128X160, rotation=0, width=None, height=None, x_offset=None, y_offset=None, invert=None, bgr=None)

print(tft.width, tft.height)                                         # Logical size, () → int
tft.fill(tft.BLACK)                                                  # Fill screen, (color) → None
tft.fill_rect(10, 10, 50, 30, tft.RED)                               # Fill rectangle, (x, y, w, h, color) → None
                                                                     # clipped to the screen; fully off screen sends nothing
tft.draw_pixel(5, 5, tft.WHITE)                                      # Set one pixel, (x, y, color) → None
tft.draw_hline(0, 45, 128, tft.YELLOW)                               # Horizontal line, (x, y, length, color) → None
tft.draw_vline(64, 0, 160, tft.CYAN)                                 # Vertical line, (x, y, length, color) → None
tft.draw_line(0, 0, 127, 159, tft.GREEN)                             # Line, (x0, y0, x1, y1, color) → None
                                                                     # Bresenham, straight runs are sent as one window
tft.draw_rect(40, 55, 48, 36, tft.MAGENTA)                           # Rectangle, (x, y, w, h, color, fill=False) → None
tft.draw_rect(48, 62, 32, 22, tft.color565(255, 128, 0), True)       # Filled rectangle, (x, y, w, h, color, fill=False) → None
                                                                     # color565 packs (r, g, b) → int RGB565
sprite = array('H', [tft.WHITE if (i // 16 + i % 16) & 1 else tft.BLUE for i in range(256)])
tft.blit(10, 100, 16, 16, sprite)                                    # Copy bitmap, (x, y, w, h, data, little_endian=False) → None
                                                                     # big-endian bytes or 16-bit values such as array('H')

tft.begin_pixels(14, 130, 100, 16)                                   # Open memory write, (x, y, w, h) → None
                                                                     # window must lie inside the screen
row = array('H', [tft.color565(x * 2, x * 2, x * 2) for x in range(100)])
for _ in range(16):
    tft.write_pixels(row)                                            # Append pixels, (data, little_endian=False) → None
tft.end_pixels()                                                     # Close memory write, () → None
time.sleep(2)

tft.set_rotation(1)                                                  # Orientation, (rotation 0..3) → None
                                                                     # MADCTL; the screen is not redrawn
tft.fill_rect(0, 0, 40, 20, tft.RED)                                 # Fill rectangle, (x, y, w, h, color) → None
tft.set_rotation(0)                                                  # Orientation, (rotation 0..3) → None
tft.set_color_order(False)                                           # Colour order, (bgr) → None
time.sleep(1)
tft.set_color_order(True)                                            # Colour order, (bgr) → None
tft.set_inversion(True)                                              # Inversion, (on) → None
time.sleep(1)
tft.set_inversion(False)                                             # Inversion, (on) → None

tft.set_scroll_area(20, 20)                                          # Scroll areas, (top=0, bottom=0) → None
                                                                     # fixed rows at top and bottom; rotation 0 only
for offset in range(0, 121, 2):
    tft.scroll(offset)                                               # Scroll, (offset) → None
    time.sleep_ms(10)
tft.scroll_off()                                                     # Leave scroll mode, () → None

tft.set_partial_area(40, 119)                                        # Partial area, (first_row, last_row) → None
time.sleep(1)
tft.partial_off()                                                    # Normal mode, () → None
tft.set_idle(True)                                                   # Idle mode (8 colours), (on) → None
time.sleep(1)
tft.set_idle(False)                                                  # Idle mode (8 colours), (on) → None
tft.set_tearing(True, False)                                         # TE output, (on, hblank=False) → None
tft.set_tearing(False)                                               # TE output, (on, hblank=False) → None
tft.set_gamma_curve(2)                                               # Gamma curve, (curve 1..4) → None
tft.set_gamma_curve(1)                                               # Gamma curve, (curve 1..4) → None

tft.set_frame_rate(1, 44, 45)                                        # Frame rate, (rtna 0..15, front=44, back=45) → None
                                                                     # 1 = about 80 Hz at 160 lines
tft.set_inversion_control(True, True, True)                          # Inversion type, (normal, idle, partial) → None
                                                                     # True = column inversion, False = dot inversion
tft.set_power_control(5, 2, 2)                                       # Analog supply, (avdd 0..7, vrhp 0..31, vrhn 0..31) → None
tft.set_gate_voltage(3, 1, 1)                                        # Gate voltages, (vgh25 0..3, vgl 0..3, vgh 0..2) → None
tft.set_vcom(14)                                                     # VCOM, (code 0..63) → None
positive = b'\x02\x1c\x07\x12\x37\x32\x29\x2d\x29\x25\x2b\x39\x00\x01\x03\x10'
negative = b'\x03\x1d\x07\x06\x2e\x2c\x29\x2d\x2e\x2e\x37\x3f\x00\x00\x02\x10'
tft.set_gamma_table(positive, negative)                              # Gamma tables, (positive 16 B, negative 16 B) → None

try:
    print(tft.read_id())                                             # Read ID bytes, () → (int, int, int)
                                                                     # needs a half-duplex wire mode
except RuntimeError as error:
    print(error)

tft.display_off()                                                    # Blank display, () → None
tft.display_on()                                                     # Show display, () → None
tft.set_backlight(False)                                             # Backlight, (on) → None
tft.set_backlight(True)                                              # Backlight, (on) → None
tft.send_command(0x13)                                               # Raw command, (command, params=b'') → None
tft.sleep()                                                          # Sleep, () → None
time.sleep(1)
tft.wake()                                                           # Wake, () → None
