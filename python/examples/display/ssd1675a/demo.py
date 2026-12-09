# SSD1675A demo: status card on a SSD1675A / IL3897 e-paper panel (160 x 296), Raspberry Pi Pico.
# Wiring: DIN=GP19, CLK=GP18, CS=GP17, DC=GP20, RST=GP21, BUSY=GP22.
# Each refresh blocks the interpreter for several seconds; the printed times include the BUSY wait.
import time
from machine import SPI, Pin
from periph.connection.display_micropython import DisplayConnection
from periph.connection.input_pin import MicroPythonPin
from periph.connection.output_pin import MicroPythonOutputPin
from periph.chips.display.ssd1675a import SSD1675AFull

spi = SPI(0, baudrate=4_000_000, polarity=0, phase=0)               # Create SPI bus, (id=0, baud=4 MHz, mode=0)
cs = MicroPythonOutputPin(17)                                        # Create CS# pin, (pin=17) → OutputPin
dc = MicroPythonOutputPin(20)                                        # Create D/C# pin, (pin=20) → OutputPin
res = MicroPythonOutputPin(21)                                       # Create RES# pin, (pin=21) → OutputPin
busy = MicroPythonPin(Pin(22, Pin.IN))                               # Create BUSY pin, (pin=22) → InputPin
connection = DisplayConnection(spi, cs, dc, res, busy,
                               reset_pulse_us=10000)                 # Create display connection, (spi, cs, dc, res, busy, reset_pulse_us=200 µs)
epd = SSD1675AFull(connection)                            # Create SSD1675A driver, (connection, width=160, height=296, busy_timeout_ms=30000 ms)

# --- Compose the status card in the framebuffer ---
# White page with a one-pixel black border and a red header bar across the top 30 rows.
epd.clear(SSD1675AFull.WHITE)                                         # Fill framebuffer, (color=WHITE)
epd.draw_rect(0, 0, 160, 296, SSD1675AFull.BLACK)                     # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
epd.draw_rect(0, 0, 160, 30, SSD1675AFull.RED, True)                  # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)

# --- Bar chart of six values ---
# Axes first, then one filled bar per value.
values = [60, 110, 80, 170, 140, 95]
epd.draw_line(12, 240, 156, 240, SSD1675AFull.BLACK)                  # Draw line, (x0, y0, x1, y1, color=BLACK)
epd.draw_line(12, 50, 12, 240, SSD1675AFull.BLACK)                    # Draw line, (x0, y0, x1, y1, color=BLACK)
for i, v in enumerate(values):
    epd.draw_rect(20 + i * 24, 240 - v, 16, v, SSD1675AFull.BLACK, True)  # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)

# --- First full update ---
# show() writes both RAM planes and blocks until BUSY goes low again.
start = time.ticks_ms()
epd.show()                                                           # Refresh panel, () → None
print('show took', time.ticks_diff(time.ticks_ms(), start) / 1000, 's')

# --- Change one bar and rewrite only its columns ---
# The third bar drops to a new value. show_region() sends only that window to RAM;
# the waveform is still a full one, so the whole panel flashes.
epd.draw_rect(68, 50, 16, 190, SSD1675AFull.WHITE, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
epd.draw_rect(68, 200, 16, 40, SSD1675AFull.BLACK, True)              # Draw rectangle, (x, y, w, h, color=BLACK, fill=False)
start = time.ticks_ms()
epd.show_region(68, 50, 16, 190)                                     # Write a RAM window and refresh, (x, y, w, h)
print('show_region took', time.ticks_diff(time.ticks_ms(), start) / 1000, 's')
start = time.ticks_ms()
epd.wait_busy()                                                      # Wait for BUSY low, (timeout_ms=30000 ms) → None
print('BUSY wait took', time.ticks_diff(time.ticks_ms(), start), 'ms')

# --- Keep the image, power down ---
# The picture stays without power; deep sleep stops the controller drawing current.
epd.sleep()                                                          # Enter deep sleep, (retain_ram=True)
