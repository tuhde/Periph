# IL0376F demo: status card on a 200 x 300 B/W/gray e-paper panel, Raspberry Pi Pico (MicroPython).
# Wiring: DIN=GP19, CLK=GP18, CS=GP17, DC=GP20, RST=GP21, BUSY=GP22.
# The refresh blocks the interpreter for tens of seconds; the printed time is the number the
# spec's Timing Constraints are missing.
import time
from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.il0376f import IL0376FFull

# The chip has no OTP waveform: WAVEFORM must be the module vendor's eight 15-byte LUTs (0x20..0x27).
# This all-zero placeholder drives nothing; replace it before expecting a picture.
WAVEFORM = bytes(120)

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)               # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
busy = MicroPythonPin(Pin(22, Pin.IN))                               # Create BUSY_N pin, (pin=22) → InputPin
connection = DisplayConnection(spi, cs, dc, res, busy)               # Create display connection, (spi, cs, dc, res, busy)
epd = IL0376FFull(connection, WAVEFORM)                              # Create IL0376F driver, (connection, waveform, width=200, height=300, busy_timeout_ms=30000)

# --- Compose the status card in the framebuffer ---
# White page, a one-pixel black border inset by 4 px (a frame on the very edge is hidden
# by the panel bezel) and a filled black header bar across the top 30 rows.
epd.clear(IL0376FFull.WHITE)                                         # Fill framebuffer, (color=WHITE)
epd.draw_rect(4, 4, 192, 292, IL0376FFull.BLACK)                     # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
epd.draw_rect(5, 5, 190, 30, IL0376FFull.BLACK, True)                # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)

# --- Bar chart of six readings ---
# Axes first, then one filled bar per value in black, Gray1 or Gray2; the tallest bar is only outlined to flag the peak.
values = [30, 55, 80, 45, 120, 90]
fills = [IL0376FFull.BLACK, IL0376FFull.GRAY1, IL0376FFull.GRAY2]
epd.draw_line(20, 270, 190, 270, IL0376FFull.BLACK)                  # Draw line, (x0, y0, x1, y1, color=BLACK)
epd.draw_line(20, 70, 20, 270, IL0376FFull.BLACK)                    # Draw line, (x0, y0, x1, y1, color=BLACK)
peak = max(values)
for i, v in enumerate(values):
    epd.draw_rect(28 + i * 28, 270 - v, 20, v, fills[i % 3], v != peak)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)

# --- Refresh and time it ---
# show() blocks for the whole DTM1/DTM2/PON/DRF/POF sequence.
start = time.ticks_ms()
epd.show()                                                           # Refresh panel, () → None
print('refresh took', time.ticks_diff(time.ticks_ms(), start) / 1000, 's')

# --- Save the image and power down ---
# The panel keeps the picture without power; power-off stops the controller drawing current.
epd.sleep()                                                          # Power off, () → None
