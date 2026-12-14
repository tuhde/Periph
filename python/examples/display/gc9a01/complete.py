# GC9A01 complete example: every Full method on a round 240x240 TFT module (MicroPython, Raspberry Pi Pico).
# Wiring: SDA=GP19 (SPI0 MOSI), SCL=GP18 (SPI0 SCK), CS=GP17, DC=GP20, RES=GP21, BL=GP22.
import time
from array import array
from machine import SPI
from periph.connection.display_micropython import DisplayConnection
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.gc9a01 import GC9A01Full

spi = SPI(0, baudrate=10_000_000, polarity=0, phase=0)              # Create SPI bus, (id=0, baud=10 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
bl = MicroPythonOutputPin(22)                                        # Create backlight pin, (pin=22) → OutputPin
connection = DisplayConnection(spi, cs, dc, res, None, bl=bl)        # Create display connection, (spi, cs, dc, res, busy=None, bl=None)

tft = GC9A01Full(connection)                                         # Create GC9A01 driver, (connection, rotation=0, mirror_x=True, invert=True, bgr=True)

print(tft.width, tft.height)                                         # Logical size, () → int
tft.fill(tft.BLACK)                                                  # Fill screen, (color) → None
tft.fill_rect(60, 40, 60, 40, tft.RED)                               # Fill rectangle, (x, y, w, h, color) → None
                                                                     # clipped to the screen; fully off screen sends nothing
tft.draw_pixel(120, 30, tft.WHITE)                                   # Set one pixel, (x, y, color) → None
tft.draw_hline(20, 90, 200, tft.YELLOW)                              # Horizontal line, (x, y, length, color) → None
tft.draw_vline(120, 20, 200, tft.CYAN)                               # Vertical line, (x, y, length, color) → None
tft.draw_line(40, 40, 199, 199, tft.GREEN)                            # Line, (x0, y0, x1, y1, color) → None
                                                                     # Bresenham, straight runs are sent as one window
tft.draw_rect(80, 80, 80, 60, tft.MAGENTA)                           # Rectangle, (x, y, w, h, color, fill=False) → None
tft.draw_rect(90, 90, 60, 40, tft.color565(255, 128, 0), True)       # Filled rectangle, (x, y, w, h, color, fill=False) → None
                                                                     # color565 packs (r, g, b) → int RGB565
sprite = array('H', [tft.WHITE if (i // 16 + i % 16) & 1 else tft.BLUE for i in range(256)])
tft.blit(60, 170, 16, 16, sprite)                                    # Copy bitmap, (x, y, w, h, data, little_endian=False) → None
                                                                     # big-endian bytes or 16-bit values such as array('H')

tft.begin_pixels(60, 190, 120, 16)                                   # Open memory write, (x, y, w, h) → None
                                                                     # window must lie inside the screen
row = array('H', [tft.color565(x * 2, x * 2, x * 2) for x in range(120)])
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
tft.set_inversion(False)                                             # Inversion, (on) → None
time.sleep(1)
tft.set_inversion(True)                                              # Inversion, (on) → None

tft.set_scroll_area(20, 20)                                          # Scroll areas, (top=0, bottom=0) → None
                                                                     # fixed rows at top and bottom; rotation 0 only
for offset in range(0, 201, 4):
    tft.scroll(offset)                                               # Scroll, (offset) → None
    time.sleep_ms(10)
tft.scroll_off()                                                     # Leave scroll mode, () → None

tft.set_partial_area(60, 179)                                        # Partial area, (first_row, last_row) → None
time.sleep(1)
tft.partial_off()                                                    # Normal mode, () → None
tft.set_idle(True)                                                   # Idle mode (8 colours), (on) → None
time.sleep(1)
tft.set_idle(False)                                                  # Idle mode (8 colours), (on) → None
tft.set_tearing(True, False)                                         # TE output, (on, hblank=False) → None
tft.set_tearing(False)                                               # TE output, (on, hblank=False) → None
try:
    tft.set_gamma_curve(1)                                           # Gamma curve, (curve) → None
except ValueError as error:                                          # not supported: the GC9A01 has no gamma curves
    print(error)

tft.set_brightness(128)                                              # Display brightness, (value 0..255) → None
                                                                     # only visible if the backlight is driven from LEDPWM
tft.set_dot_inversion(2)                                             # Drive inversion, (dots 0, 1, 2, 4, 8) → None
tft.set_dot_inversion(4)                                             # Drive inversion, (dots 0, 1, 2, 4, 8) → None
tft.set_power_control(19, 19, 34)                                    # Grayscale voltages, (vreg1a 0..127, vreg1b 0..127, vrh 0..63) → None
positive = b'\x45\x09\x08\x08\x26\x2a\x43\x70\x72\x36\x37\x6f'
negative = b'\x45\x09\x08\x08\x26\x2a\x43\x70\x72\x36\x37\x6f'
tft.set_gamma_table(positive, negative)                              # Gamma tables, (positive 12 B, negative 12 B) → None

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
