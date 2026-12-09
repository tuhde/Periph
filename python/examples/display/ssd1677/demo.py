# SSD1677 demo: status card on a SSD1677 800 x 480 e-paper panel, Raspberry Pi Pico.
# Wiring: DIN=GP19, CLK=GP18, CS=GP17, DC=GP20, RST=GP21, BUSY=GP22.
# Each refresh blocks the interpreter for several seconds; the printed times include the BUSY wait.
import time
from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.ssd1677 import SSD1677Full

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)               # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
busy = MicroPythonPin(Pin(22, Pin.IN))                               # Create BUSY pin, (pin=22) → InputPin
connection = DisplayConnection(spi, cs, dc, res, busy,
                               reset_pulse_us=10000)                 # Create display connection, (spi, cs, dc, res, busy, reset_pulse_us=200 µs)
epd = SSD1677Full(connection)                            # Create SSD1677 driver, (connection, width=800, height=480, busy_timeout_ms=60000 ms)

# --- Compose the status card in the framebuffer ---
# White page with a one-pixel black border and a red header bar across the top 60 rows.
epd.clear(SSD1677Full.WHITE)                                         # Fill framebuffer, (color=WHITE)
epd.draw_rect(0, 0, 800, 480, SSD1677Full.BLACK)                     # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
epd.draw_rect(0, 0, 800, 60, SSD1677Full.RED, True)                  # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)

# --- Bar chart of six values ---
# Axes first, then one filled bar per value.
values = [45, 80, 60, 135, 105, 70]
epd.draw_line(40, 440, 760, 440, SSD1677Full.BLACK)                  # Draw line, (x0, y0, x1, y1, color=BLACK)
epd.draw_line(40, 80, 40, 440, SSD1677Full.BLACK)                    # Draw line, (x0, y0, x1, y1, color=BLACK)
for i, v in enumerate(values):
    epd.draw_rect(60 + i * 100, 440 - 2 * v, 64, 2 * v, SSD1677Full.BLACK, True)  # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)

# --- First full update ---
# show() writes both RAM planes and blocks until BUSY goes low again.
start = time.ticks_ms()
epd.show()                                                           # Refresh panel, () → None
print('show took', time.ticks_diff(time.ticks_ms(), start) / 1000, 's')

# --- Change one bar and rewrite only its columns ---
# The third bar drops to a new value. show_region() sends only that window to RAM;
# the waveform is still a full one, so the whole panel flashes.
epd.draw_rect(260, 80, 64, 360, SSD1677Full.WHITE, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
epd.draw_rect(260, 340, 64, 100, SSD1677Full.BLACK, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
start = time.ticks_ms()
epd.show_region(260, 80, 64, 360)                                     # Write a RAM window and refresh, (x, y, w, h)
print('show_region took', time.ticks_diff(time.ticks_ms(), start) / 1000, 's')
start = time.ticks_ms()
epd.wait_busy()                                                      # Wait for BUSY low, (timeout_ms=60000 ms) → None
print('BUSY wait took', time.ticks_diff(time.ticks_ms(), start), 'ms')

# --- Keep the image, power down ---
# The picture stays without power; deep sleep stops the controller drawing current.
epd.sleep()                                                          # Enter deep sleep, ()
